package exchangecore.engine;

import exchangecore.domain.Order;
import exchangecore.domain.OrderCommand;
import exchangecore.domain.OrderSide;
import exchangecore.domain.OrderType;
import exchangecore.domain.TradeEvent;
import exchangecore.pool.ObjectPool;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The core deterministic Matching Engine. Runs exclusively on the single JVM
 * thread
 * consuming events from the Disruptor.
 */
public final class MatchingEngine {
    private final BalanceManager balanceManager;
    private final Map<String, OrderBook> books = new HashMap<>();
    private final ObjectPool<Order> orderPool;
    private final ObjectPool<TradeEvent> tradePool;

    // Track resting orders by ID for O(1) cancel assuming we have a map
    private final Map<String, Order> openOrders = new HashMap<>(1024 * 1024);

    public MatchingEngine(BalanceManager balanceManager, ObjectPool<Order> orderPool,
            ObjectPool<TradeEvent> tradePool) {
        this.balanceManager = balanceManager;
        this.orderPool = orderPool;
        this.tradePool = tradePool;
    }

    public void process(OrderCommand cmd, Consumer<TradeEvent> tradeCallback) {
        if (cmd.type == OrderType.CANCEL) {
            cancelOrder(cmd);
            return;
        }

        String[] assets = cmd.tradingPair.split("_");
        String baseAsset = assets[0];
        String quoteAsset = assets[1];

        // Validations
        if (cmd.quantity <= 0)
            return;
        if (cmd.type == OrderType.LIMIT && cmd.price <= 0)
            return;

        // Escrow funds up front for LIMIT orders
        if (cmd.type == OrderType.LIMIT) {
            boolean reserved = reserveFunds(cmd, baseAsset, quoteAsset);
            if (!reserved) {
                return; // Insufficient funds
            }
        }

        OrderBook book = books.computeIfAbsent(cmd.tradingPair, OrderBook::new);

        long remainingQty = cmd.quantity;

        // Match against opposite side
        while (remainingQty > 0) {
            ArrayDeque<Order> bestQueue = book.peekBestOppositeQueue(cmd.side);
            if (bestQueue == null)
                break;

            Order passive = bestQueue.peek();
            if (passive == null)
                break;

            // Price Check
            if (cmd.type == OrderType.LIMIT) {
                if (cmd.side == OrderSide.BUY && cmd.price < passive.price)
                    break; // Aggressor won't pay the ask
                if (cmd.side == OrderSide.SELL && cmd.price > passive.price)
                    break; // Aggressor won't sell at bid
            }

            long matchPrice = passive.price;
            long matchQty = Math.min(remainingQty, passive.remainingQuantity);

            // Verify market order funds dynamically, since they have no upfront reserve
            if (cmd.type == OrderType.MARKET) {
                if (cmd.side == OrderSide.BUY) {
                    long requiredQuote = matchPrice * matchQty;
                    boolean reserved = balanceManager.reserve(cmd.userId, quoteAsset, requiredQuote);
                    if (!reserved) {
                        break; // Exhausted available funds
                    }
                } else {
                    boolean reserved = balanceManager.reserve(cmd.userId, baseAsset, matchQty);
                    if (!reserved) {
                        break;
                    }
                }
            }

            // Execute Trade
            passive.remainingQuantity -= matchQty;
            remainingQty -= matchQty;

            // Balance Settle
            String buyerId = cmd.side == OrderSide.BUY ? cmd.userId : passive.userId;
            String sellerId = cmd.side == OrderSide.SELL ? cmd.userId : passive.userId;
            balanceManager.settleTrade(buyerId, sellerId, baseAsset, quoteAsset, matchPrice, matchQty);

            // Generate Trade Event
            TradeEvent trade = tradePool.borrow();
            trade.tradeId = "T-" + System.nanoTime();
            trade.tradingPair = cmd.tradingPair;
            trade.price = matchPrice;
            trade.quantity = matchQty;
            trade.aggressorOrderId = cmd.orderId;
            trade.passiveOrderId = passive.orderId;
            trade.aggressorUserId = cmd.userId;
            trade.passiveUserId = passive.userId;
            trade.timestampNanos = cmd.timestamp;

            if (tradeCallback != null) {
                tradeCallback.accept(trade);
            }
            // Recycle event
            trade.reset();
            tradePool.release(trade);

            if (passive.remainingQuantity == 0) {
                bestQueue.poll();
                openOrders.remove(passive.orderId);
                book.cleanupEmptyPriceLevel(cmd.side);
                passive.reset();
                orderPool.release(passive);
            }
        }

        // Rest order if LIMIT and has remaining qty
        if (cmd.type == OrderType.LIMIT && remainingQty > 0) {
            Order order = orderPool.borrow();
            order.sequenceNumber = cmd.sequenceNumber;
            order.orderId = cmd.orderId;
            order.userId = cmd.userId;
            order.side = cmd.side;
            order.price = cmd.price;
            order.originalQuantity = cmd.quantity;
            order.remainingQuantity = remainingQty;
            order.timestampNanos = cmd.timestamp;

            book.addOrder(order);
            openOrders.put(order.orderId, order);
        } else if (cmd.type == OrderType.LIMIT && remainingQty < cmd.quantity && remainingQty == 0) {
            // Fully filled. Nothing to do.
        }
    }

    private boolean reserveFunds(OrderCommand cmd, String baseAsset, String quoteAsset) {
        if (cmd.side == OrderSide.BUY) {
            long requiredQuote = (cmd.price * cmd.quantity) / 1_00000000L;
            return balanceManager.reserve(cmd.userId, quoteAsset, requiredQuote);
        } else {
            return balanceManager.reserve(cmd.userId, baseAsset, cmd.quantity);
        }
    }

    private void cancelOrder(OrderCommand cmd) {
        Order resting = openOrders.remove(cmd.orderId);
        if (resting != null) {
            OrderBook book = books.get(cmd.tradingPair);
            if (book != null) {
                book.removeOrder(resting);
            }

            // Refund unfulfilled parts
            String[] assets = cmd.tradingPair.split("_");
            if (resting.side == OrderSide.BUY) {
                balanceManager.release(resting.userId, assets[1], resting.price * resting.remainingQuantity);
            } else {
                balanceManager.release(resting.userId, assets[0], resting.remainingQuantity);
            }

            resting.reset();
            orderPool.release(resting);
        }
    }
}

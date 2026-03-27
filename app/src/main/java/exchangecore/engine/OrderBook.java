package exchangecore.engine;

import exchangecore.domain.Order;
import exchangecore.domain.OrderSide;

import java.util.ArrayDeque;
import java.util.TreeMap;

/**
 * In-memory L2 Order Book adhering strictly to Price-Time priority.
 * Designed to execute on a single thread. Avoids Double/Float math.
 */
public final class OrderBook {
    public final String tradingPair;

    // Bids (Buy Orders) - Sorted Descending (Highest price first)
    private final TreeMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(
            (price1, price2) -> Long.compare(price2, price1));

    // Asks (Sell Orders) - Sorted Ascending (Lowest price first)
    private final TreeMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();

    public OrderBook(String tradingPair) {
        this.tradingPair = tradingPair;
    }

    public void addOrder(Order order) {
        TreeMap<Long, ArrayDeque<Order>> sideBook = (order.side == OrderSide.BUY) ? bids : asks;
        sideBook.computeIfAbsent(order.price, k -> new ArrayDeque<>()).add(order);
    }

    public void removeOrder(Order order) {
        TreeMap<Long, ArrayDeque<Order>> sideBook = (order.side == OrderSide.BUY) ? bids : asks;
        ArrayDeque<Order> queue = sideBook.get(order.price);

        if (queue != null) {
            queue.remove(order);
            if (queue.isEmpty()) {
                sideBook.remove(order.price);
            }
        }
    }

    /**
     * @return The best bid price available, or 0 if empty
     */
    public long getBestBidPrice() {
        return bids.isEmpty() ? 0L : bids.firstKey();
    }

    /**
     * @return The best ask price available, or Long.MAX_VALUE if empty
     */
    public long getBestAskPrice() {
        return asks.isEmpty() ? Long.MAX_VALUE : asks.firstKey();
    }

    /**
     * Peeks at the queue for the absolute best price matching the aggressor's
     * opposite side.
     */
    public ArrayDeque<Order> peekBestOppositeQueue(OrderSide aggressorSide) {
        TreeMap<Long, ArrayDeque<Order>> oppositeBook = (aggressorSide == OrderSide.BUY) ? asks : bids;
        return oppositeBook.isEmpty() ? null : oppositeBook.firstEntry().getValue();
    }

    /**
     * Cleans up the price level if the queue is empty after matches.
     */
    public void cleanupEmptyPriceLevel(OrderSide aggressorSide) {
        TreeMap<Long, ArrayDeque<Order>> oppositeBook = (aggressorSide == OrderSide.BUY) ? asks : bids;
        if (!oppositeBook.isEmpty() && oppositeBook.firstEntry().getValue().isEmpty()) {
            oppositeBook.pollFirstEntry();
        }
    }
}

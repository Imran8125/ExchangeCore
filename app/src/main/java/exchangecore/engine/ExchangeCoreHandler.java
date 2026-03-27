package exchangecore.engine;

import com.lmax.disruptor.EventHandler;
import exchangecore.disruptor.ExchangeEvent;
import exchangecore.domain.Order;
import exchangecore.domain.TradeEvent;
import exchangecore.pool.ObjectPool;

public class ExchangeCoreHandler implements EventHandler<ExchangeEvent> {
    private final MatchingEngine matchingEngine;

    public ExchangeCoreHandler(BalanceManager balanceManager) {
        ObjectPool<Order> orderPool = new ObjectPool<>(1048576, Order::new); // 1M capacity
        ObjectPool<TradeEvent> tradePool = new ObjectPool<>(65536, TradeEvent::new);
        this.matchingEngine = new MatchingEngine(balanceManager, orderPool, tradePool);
    }

    @Override
    public void onEvent(ExchangeEvent event, long sequence, boolean endOfBatch) {
        exchangecore.domain.OrderCommand cmd = event.getOrderCommand();
        // Construct JSON manually for performance
        String cmdJson = "{\"eventType\":\"ORDER\",\"orderId\":\"" + cmd.orderId + "\",\"pair\":\"" + cmd.tradingPair + "\",\"side\":\"" + cmd.side + "\",\"price\":" + cmd.price + ",\"qty\":" + cmd.quantity + ",\"type\":\"" + cmd.type + "\"}";
        exchangecore.api.RestGateway.broadcastMarketData(cmdJson);

        matchingEngine.process(cmd, trade -> {
            String tradeJson = "{\"eventType\":\"TRADE\",\"tradeId\":\"" + trade.tradeId + "\",\"pair\":\"" + trade.tradingPair + "\",\"price\":" + trade.price + ",\"qty\":" + trade.quantity + "}";
            exchangecore.api.RestGateway.broadcastMarketData(tradeJson);
        });
    }

    public MatchingEngine getMatchingEngine() {
        return matchingEngine;
    }
}

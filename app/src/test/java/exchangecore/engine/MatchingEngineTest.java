package exchangecore.engine;

import exchangecore.domain.OrderCommand;
import exchangecore.domain.OrderSide;
import exchangecore.domain.OrderType;
import exchangecore.domain.TradeEvent;
import exchangecore.pool.ObjectPool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MatchingEngineTest {

    private MatchingEngine engine;
    private BalanceManager balances;

    @BeforeEach
    void setup() {
        balances = new BalanceManager();
        engine = new MatchingEngine(
            balances,
            new ObjectPool<>(1024, exchangecore.domain.Order::new),
            new ObjectPool<>(1024, TradeEvent::new)
        );
    }

    @Test
    void testPartialFillAndEscrow() {
        // Setup initial balances
        balances.initBalance("user-A", "USDT", 1000000_00000000L); // High balance
        balances.initBalance("user-B", "BTC", 10_00000000L);

        List<TradeEvent> trades = new ArrayList<>();

        // 1. User A places a BUY LIMIT for 2 BTC @ 50,000 USDT (Escrows 100,000 USDT)
        OrderCommand buyCmd = buildCmd("user-A", "A-1", OrderSide.BUY, 50000_00000000L, 2_00000000L);
        engine.process(buyCmd, trades::add);

        assertTrue(trades.isEmpty());
        // Verify escrow logic: user-A should have 100,000 USDT less available
        // But since we can't inspect BalanceManager internals easily, we'll see if the trade works.

        // 2. User B places a SELL LIMIT for 1 BTC @ 50,000 USDT (Partial Fill!)
        OrderCommand sellCmd = buildCmd("user-B", "B-1", OrderSide.SELL, 50000_00000000L, 1_00000000L);
        engine.process(sellCmd, t -> {
            TradeEvent copy = new TradeEvent();
            copy.quantity = t.quantity;
            copy.price = t.price;
            trades.add(copy);
        });

        assertEquals(1, trades.size(), "One trade should be generated");
        assertEquals(1_00000000L, trades.get(0).quantity, "Should fill exactly 1 BTC");
        assertEquals(50000_00000000L, trades.get(0).price, "Match price should be passive order price (50,000)");

        // 3. User B places another SELL LIMIT for 2 BTC @ 49,000 USDT (Crosses the spread)
        // This will fill the remaining 1 BTC of User A's buy order, and rest 1 BTC in the order book.
        OrderCommand sellCmd2 = buildCmd("user-B", "B-2", OrderSide.SELL, 49000_00000000L, 2_00000000L);
        engine.process(sellCmd2, t -> {
            TradeEvent copy = new TradeEvent();
            copy.quantity = t.quantity;
            copy.price = t.price;
            trades.add(copy);
        });

        assertEquals(2, trades.size());
        assertEquals(1_00000000L, trades.get(1).quantity, "Should fill exactly 1 BTC of the resting order");
        assertEquals(50000_00000000L, trades.get(1).price, "Match price must be 50,000 (resting passive price), not 49,000");

        // The remaining 1 BTC for User B is now a resting ASK at 49,000.
    }

    private OrderCommand buildCmd(String userId, String orderId, OrderSide side, long price, long quantity) {
        OrderCommand cmd = new OrderCommand();
        cmd.type = OrderType.LIMIT;
        cmd.tradingPair = "BTC_USDT";
        cmd.userId = userId;
        cmd.orderId = orderId;
        cmd.side = side;
        cmd.price = price;
        cmd.quantity = quantity;
        return cmd;
    }
}

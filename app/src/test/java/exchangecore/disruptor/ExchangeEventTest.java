package exchangecore.disruptor;

import exchangecore.domain.OrderCommand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExchangeEventTest {

    @Test
    void factoryCreatesPreAllocatedEvent() {
        ExchangeEvent event = ExchangeEvent.FACTORY.newInstance();
        assertNotNull(event);
        assertNotNull(event.getOrderCommand(), "Embedded OrderCommand must be pre-allocated");
        assertEquals(0L, event.getSequenceNumber());
    }

    @Test
    void clearResetsAllFields() {
        ExchangeEvent event = ExchangeEvent.FACTORY.newInstance();

        // Populate the event
        event.setSequenceNumber(42L);
        OrderCommand cmd = event.getOrderCommand();
        cmd.sequenceNumber = 42L;
        cmd.tradingPair = "BTC_USDT";
        cmd.userId = "user1";
        cmd.orderId = "order1";
        cmd.price = 65000L;
        cmd.quantity = 100L;

        // Clear
        event.clear();

        assertEquals(0L, event.getSequenceNumber());
        assertEquals(0L, cmd.sequenceNumber);
        assertNull(cmd.tradingPair);
        assertNull(cmd.userId);
        assertNull(cmd.orderId);
        assertEquals(0L, cmd.price);
        assertEquals(0L, cmd.quantity);
    }

    @Test
    void embeddedOrderCommandIsSameInstance() {
        ExchangeEvent event = ExchangeEvent.FACTORY.newInstance();
        OrderCommand ref1 = event.getOrderCommand();
        OrderCommand ref2 = event.getOrderCommand();
        assertSame(ref1, ref2, "Must return the same pre-allocated instance, not a new one");
    }
}

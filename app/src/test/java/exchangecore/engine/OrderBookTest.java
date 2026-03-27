package exchangecore.engine;

import exchangecore.domain.Order;
import exchangecore.domain.OrderSide;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;

import static org.junit.jupiter.api.Assertions.*;

class OrderBookTest {

    private OrderBook book;

    @BeforeEach
    void setUp() {
        book = new OrderBook("BTC_USDT");
    }

    private Order createOrder(OrderSide side, long price, long seq) {
        Order o = new Order();
        o.side = side;
        o.price = price;
        o.sequenceNumber = seq;
        return o;
    }

    @Test
    void testPriceTimePriority_Bids() {
        // Highest price first, then FIFO within same price (seq 1 arrives before seq 2)
        book.addOrder(createOrder(OrderSide.BUY, 65000L, 1L)); // A - arrives first
        book.addOrder(createOrder(OrderSide.BUY, 65000L, 2L)); // B - arrives second
        book.addOrder(createOrder(OrderSide.BUY, 64900L, 3L)); // C - different price level

        assertEquals(65000L, book.getBestBidPrice());

        ArrayDeque<Order> queue = book.peekBestOppositeQueue(OrderSide.SELL);
        assertNotNull(queue);
        assertEquals(2, queue.size());
        
        // Sequence 1 should be first
        assertEquals(1L, queue.poll().sequenceNumber);
        assertEquals(2L, queue.poll().sequenceNumber);
    }

    @Test
    void testPriceTimePriority_Asks() {
        // Lowest price first, then FIFO within same price (seq 1 arrives before seq 2)
        book.addOrder(createOrder(OrderSide.SELL, 65100L, 1L)); // A - arrives first
        book.addOrder(createOrder(OrderSide.SELL, 65100L, 2L)); // B - arrives second
        book.addOrder(createOrder(OrderSide.SELL, 65200L, 3L)); // C - different price level

        assertEquals(65100L, book.getBestAskPrice());

        ArrayDeque<Order> queue = book.peekBestOppositeQueue(OrderSide.BUY);
        assertNotNull(queue);
        assertEquals(2, queue.size());
        
        // Sequence 1 should be first
        assertEquals(1L, queue.poll().sequenceNumber);
        assertEquals(2L, queue.poll().sequenceNumber);
    }
}

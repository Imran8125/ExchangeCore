package exchangecore.domain;

/**
 * Represents a resting or matching order within the OrderBook.
 * Designed to be mutable and pooled.
 */
public final class Order {
    public long sequenceNumber;
    public String orderId;
    public String userId;
    public OrderSide side;
    public long price;
    public long originalQuantity;
    public long remainingQuantity;
    public long timestampNanos;

    public void reset() {
        this.sequenceNumber = 0L;
        this.orderId = null;
        this.userId = null;
        this.side = null;
        this.price = 0L;
        this.originalQuantity = 0L;
        this.remainingQuantity = 0L;
        this.timestampNanos = 0L;
    }
}

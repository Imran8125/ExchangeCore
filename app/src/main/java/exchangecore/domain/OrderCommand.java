package exchangecore.domain;

/**
 * Represents an incoming command to the Exchange Core.
 * This class is designed to be fully mutable and pooled to avoid allocations.
 * Strings are avoided in the hot path, but string IDs could be managed as long IDs or fixed char arrays later.
 */
public final class OrderCommand {
    public long sequenceNumber;    // set by sequencer
    public long timestamp;         // nanoseconds (System.nanoTime())
    
    // Trading pair could be represented as an int id in a real HFT system. 
    // Kept as String for V1 simplicity.
    public String tradingPair;     
    public String userId;
    public String orderId;         // client-assigned UUID
    
    public OrderType type;         // LIMIT | MARKET | CANCEL
    public OrderSide side;         // BUY | SELL
    
    public long price;             // scaled integer (0 for MARKET)
    public long quantity;          // scaled integer

    public void reset() {
        this.sequenceNumber = 0L;
        this.timestamp = 0L;
        this.tradingPair = null;
        this.userId = null;
        this.orderId = null;
        this.type = null;
        this.side = null;
        this.price = 0L;
        this.quantity = 0L;
    }
}

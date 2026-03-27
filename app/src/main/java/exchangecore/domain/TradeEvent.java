package exchangecore.domain;

/**
 * Represents a trade execution event resulting from a match.
 * Designed to be conditionally mutable and pooled for ring buffer dispatch.
 */
public final class TradeEvent {
    public String tradeId;
    public String tradingPair;
    public long price;
    public long quantity;
    public String aggressorOrderId;
    public String passiveOrderId;
    public String aggressorUserId;
    public String passiveUserId;
    public long timestampNanos;

    public void reset() {
        this.tradeId = null;
        this.tradingPair = null;
        this.price = 0L;
        this.quantity = 0L;
        this.aggressorOrderId = null;
        this.passiveOrderId = null;
        this.aggressorUserId = null;
        this.passiveUserId = null;
        this.timestampNanos = 0L;
    }
}

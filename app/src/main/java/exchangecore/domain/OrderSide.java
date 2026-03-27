package exchangecore.domain;

/**
 * Represents the trading side for a given limit or market order.
 */
public enum OrderSide {
    BUY,
    SELL;

    public OrderSide opposite() {
        return this == BUY ? SELL : BUY;
    }
}

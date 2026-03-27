package exchangecore.disruptor;

import com.lmax.disruptor.EventFactory;
import exchangecore.domain.TradeEvent;

/**
 * Represents an outbound public market data event.
 */
public final class MarketDataEvent {
    public final TradeEvent tradeEvent = new TradeEvent();
    
    public static final EventFactory<MarketDataEvent> FACTORY = MarketDataEvent::new;
}

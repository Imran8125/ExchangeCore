package exchangecore.disruptor;

import com.lmax.disruptor.EventHandler;

/**
 * Reads core state mutations and publishes outbound updates.
 */
public final class EventPublisherHandler implements EventHandler<MarketDataEvent> {
    
    private long publishedCount = 0;

    @Override
    public void onEvent(MarketDataEvent event, long sequence, boolean endOfBatch) {
        publishedCount++;
        // In a full implementation, this would serialize the event onto a UDP multicast socket 
        // or a WebSocket gateway ring buffer.
    }
    
    public long getPublishedCount() {
        return publishedCount;
    }
}

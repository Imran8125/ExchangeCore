package exchangecore.disruptor;

import com.lmax.disruptor.EventFactory;
import exchangecore.domain.OrderCommand;

/**
 * Pre-allocated envelope occupying each slot in the LMAX Disruptor ring buffer.
 * Contains an embedded {@link OrderCommand} that is populated by the Sequencer
 * and consumed by downstream handlers (JournalWriter, ExchangeCore).
 *
 * This class is NEVER instantiated after startup — the EventFactory pre-fills
 * every ring buffer slot, achieving zero-allocation on the hot path.
 */
public final class ExchangeEvent {

    private final OrderCommand orderCommand = new OrderCommand();
    private long sequenceNumber;

    /**
     * @return The embedded, mutable OrderCommand for this ring buffer slot.
     */
    public OrderCommand getOrderCommand() {
        return orderCommand;
    }

    public long getSequenceNumber() {
        return sequenceNumber;
    }

    public void setSequenceNumber(long sequenceNumber) {
        this.sequenceNumber = sequenceNumber;
    }

    /**
     * Clears this event after processing. Called by the last consumer
     * in the dependency chain to prepare the slot for reuse.
     */
    public void clear() {
        this.sequenceNumber = 0L;
        this.orderCommand.reset();
    }

    /**
     * Factory that pre-allocates ExchangeEvent instances for every ring buffer slot.
     * Each event already contains a fully initialized (but empty) OrderCommand.
     */
    public static final EventFactory<ExchangeEvent> FACTORY = ExchangeEvent::new;
}

package exchangecore.disruptor;

import com.lmax.disruptor.RingBuffer;
import exchangecore.domain.OrderCommand;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The Sequencer is the single-producer gateway into the LMAX Disruptor pipeline.
 * It stamps each incoming {@link OrderCommand} with a monotonically increasing
 * sequence number and a nanosecond timestamp, then publishes the event to the
 * ring buffer for downstream handlers (JournalWriter, ExchangeCore).
 *
 * <h3>Thread Safety</h3>
 * The sequence counter uses {@link AtomicLong} to support concurrent submissions
 * from multiple gateway threads. The Disruptor ring buffer itself handles
 * producer coordination via its built-in claiming mechanism.
 */
public final class SequencerService {

    private final RingBuffer<ExchangeEvent> ringBuffer;
    private final AtomicLong sequenceCounter = new AtomicLong(0);

    public SequencerService(RingBuffer<ExchangeEvent> ringBuffer) {
        this.ringBuffer = ringBuffer;
    }

    /**
     * Submits an order command into the Disruptor pipeline.
     *
     * <ol>
     *   <li>Claims the next available slot in the ring buffer.</li>
     *   <li>Stamps the command with a monotonic sequence number.</li>
     *   <li>Stamps the command with the current nano timestamp.</li>
     *   <li>Copies all fields into the pre-allocated ring buffer slot.</li>
     *   <li>Publishes the sequence, making it visible to consumers.</li>
     * </ol>
     *
     * @param cmd the incoming order command (data is copied, not retained)
     * @return the assigned sequence number
     */
    public long submitOrder(OrderCommand cmd) {
        long seq = ringBuffer.next();
        try {
            ExchangeEvent event = ringBuffer.get(seq);

            // Stamp sequence and timestamp
            long monotonic = sequenceCounter.incrementAndGet();
            cmd.sequenceNumber = monotonic;
            cmd.timestamp = System.nanoTime();

            // Copy fields into the pre-allocated ring buffer slot
            OrderCommand slot = event.getOrderCommand();
            slot.sequenceNumber = cmd.sequenceNumber;
            slot.timestamp = cmd.timestamp;
            slot.tradingPair = cmd.tradingPair;
            slot.userId = cmd.userId;
            slot.orderId = cmd.orderId;
            slot.type = cmd.type;
            slot.side = cmd.side;
            slot.price = cmd.price;
            slot.quantity = cmd.quantity;

            event.setSequenceNumber(monotonic);
        } finally {
            ringBuffer.publish(seq);
        }

        return cmd.sequenceNumber;
    }

    /**
     * @return the current value of the monotonic sequence counter.
     */
    public long getCurrentSequence() {
        return sequenceCounter.get();
    }
}

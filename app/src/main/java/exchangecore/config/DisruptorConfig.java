package exchangecore.config;

import com.lmax.disruptor.BusySpinWaitStrategy;
import com.lmax.disruptor.WaitStrategy;
import com.lmax.disruptor.YieldingWaitStrategy;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.dsl.ProducerType;
import exchangecore.disruptor.ExchangeEvent;
import exchangecore.disruptor.SequencerService;
import exchangecore.journal.JournalWriter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Factory that creates and wires the complete LMAX Disruptor topology for the
 * ExchangeCore system.
 *
 * <h3>Topology (Sprint 2)</h3>
 * <pre>
 * SequencerService ──► Ring Buffer ──► JournalWriter (EventHandler)
 *                                  └──► [Placeholder for ExchangeCore - Sprint 3]
 * </pre>
 *
 * <h3>Configuration</h3>
 * <ul>
 *   <li><strong>Ring buffer size:</strong> 1,048,576 slots (power of 2, ~1M)</li>
 *   <li><strong>Wait strategy:</strong> {@link BusySpinWaitStrategy} (default) for
 *       ultra-low latency, or {@link YieldingWaitStrategy} for reduced CPU usage.</li>
 *   <li><strong>Producer type:</strong> {@link ProducerType#SINGLE} — only the
 *       SequencerService publishes events.</li>
 * </ul>
 */
public final class DisruptorConfig {

    /** Default ring buffer size: 2^20 = 1,048,576 */
    public static final int DEFAULT_RING_BUFFER_SIZE = 1 << 20;

    private final Disruptor<ExchangeEvent> disruptor;
    private final SequencerService sequencerService;
    private final JournalWriter journalWriter;

    /**
     * Creates the Disruptor topology with default settings (BusySpinWaitStrategy,
     * 1M ring buffer, journal in the specified directory).
     *
     * @param journalPath path to the journal file
     * @throws IOException if the journal file cannot be created/mapped
     */
    public DisruptorConfig(Path journalPath) throws IOException {
        this(journalPath, DEFAULT_RING_BUFFER_SIZE, new BusySpinWaitStrategy());
    }

    /**
     * Creates the Disruptor topology with custom settings.
     *
     * @param journalPath    path to the journal file
     * @param ringBufferSize ring buffer size (must be a power of 2)
     * @param waitStrategy   the Disruptor wait strategy
     * @throws IOException if the journal file cannot be created/mapped
     */
    public DisruptorConfig(Path journalPath, int ringBufferSize, WaitStrategy waitStrategy) throws IOException {
        this(journalPath, ringBufferSize, waitStrategy, 256L * 1024 * 1024);
    }

    /**
     * Creates the Disruptor topology with fully custom settings.
     *
     * @param journalPath     path to the journal file
     * @param ringBufferSize  ring buffer size (must be a power of 2)
     * @param waitStrategy    the Disruptor wait strategy
     * @param journalFileSize pre-allocated journal file size in bytes
     * @throws IOException if the journal file cannot be created/mapped
     */
    @SuppressWarnings("unchecked")
    public DisruptorConfig(Path journalPath, int ringBufferSize, WaitStrategy waitStrategy, long journalFileSize)
            throws IOException {

        // Validate power of 2
        if (Integer.bitCount(ringBufferSize) != 1) {
            throw new IllegalArgumentException("Ring buffer size must be a power of 2, got: " + ringBufferSize);
        }

        // Named thread factory for the Disruptor consumer threads
        ThreadFactory threadFactory = new ThreadFactory() {
            private final AtomicInteger counter = new AtomicInteger(0);

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "disruptor-consumer-" + counter.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
        };

        // Create the journal writer
        this.journalWriter = new JournalWriter(journalPath, journalFileSize);

        // Build the Disruptor
        this.disruptor = new Disruptor<>(
                ExchangeEvent.FACTORY,
                ringBufferSize,
                threadFactory,
                ProducerType.SINGLE,
                waitStrategy
        );

        // Wire handlers: JournalWriter processes every event
        // In Sprint 3, the ExchangeCore handler will be added here in parallel (multicast)
        this.disruptor.handleEventsWith(journalWriter);

        // Create the sequencer service bound to this ring buffer
        this.sequencerService = new SequencerService(disruptor.getRingBuffer());
    }

    /**
     * Starts the Disruptor, launching consumer threads.
     */
    public void start() {
        disruptor.start();
    }

    /**
     * Gracefully shuts down the Disruptor and closes the journal.
     */
    public void shutdown() {
        disruptor.shutdown();
        try {
            journalWriter.close();
        } catch (IOException e) {
            throw new RuntimeException("Failed to close journal writer", e);
        }
    }

    public SequencerService getSequencerService() {
        return sequencerService;
    }

    public JournalWriter getJournalWriter() {
        return journalWriter;
    }

    public Disruptor<ExchangeEvent> getDisruptor() {
        return disruptor;
    }
}

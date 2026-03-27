package exchangecore.disruptor;

import com.lmax.disruptor.YieldingWaitStrategy;
import exchangecore.config.DisruptorConfig;
import exchangecore.domain.OrderCommand;
import exchangecore.domain.OrderSide;
import exchangecore.domain.OrderType;
import exchangecore.journal.JournalWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class DisruptorIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void pushOneMillionCommandsThroughPipeline() throws Exception {
        Path journalFile = tempDir.resolve("integration.journal");
        int totalCommands = 1_000_000;

        // Use YieldingWaitStrategy for test stability (BusySpin hogs CPU in CI)
        // Use a smaller ring buffer (65536) to reduce memory in tests
        // Use a larger journal file (64 MB) to fit 1M records
        DisruptorConfig config = new DisruptorConfig(
                journalFile,
                65536,   // ring buffer size (power of 2)
                new YieldingWaitStrategy(),
                128L * 1024 * 1024  // 128 MB journal (1M records × ~72 bytes ≈ 72 MB)
        );

        config.start();

        SequencerService sequencer = config.getSequencerService();

        // Reusable command object (simulates gateway behavior)
        OrderCommand cmd = new OrderCommand();

        long startNanos = System.nanoTime();

        for (int i = 0; i < totalCommands; i++) {
            cmd.reset();
            cmd.tradingPair = "BTC_USDT";
            cmd.userId = "user-1";
            cmd.orderId = "ord-" + i;
            cmd.type = OrderType.LIMIT;
            cmd.side = (i % 2 == 0) ? OrderSide.BUY : OrderSide.SELL;
            cmd.price = 65000_00000000L;
            cmd.quantity = 1_00000000L;

            sequencer.submitOrder(cmd);
        }

        long elapsedNanos = System.nanoTime() - startNanos;

        // Wait for the journal writer to process all events
        // Poll until the record count matches or timeout
        JournalWriter journal = config.getJournalWriter();
        long deadline = System.currentTimeMillis() + 60_000; // 60 second timeout
        while (journal.getRecordCount() < totalCommands && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }

        config.shutdown();

        // Assertions
        assertEquals(totalCommands, journal.getRecordCount(),
                "All commands must be journaled");
        assertEquals(totalCommands, sequencer.getCurrentSequence(),
                "Sequence counter must match total commands submitted");

        // Verify monotonic sequence numbers in the journal
        AtomicLong lastSeq = new AtomicLong(0);
        AtomicLong readCount = new AtomicLong(0);

        long journalRecords = JournalWriter.readAll(journalFile, (decoded, index) -> {
            assertTrue(decoded.sequenceNumber > lastSeq.get(),
                    "Sequence must be monotonically increasing: prev=" + lastSeq.get()
                            + " current=" + decoded.sequenceNumber);
            lastSeq.set(decoded.sequenceNumber);
            readCount.incrementAndGet();
        });

        assertEquals(totalCommands, journalRecords,
                "Journal replay must return all records");

        // Print throughput (informational)
        double elapsedMs = elapsedNanos / 1_000_000.0;
        double throughput = totalCommands / (elapsedMs / 1000.0);
        System.out.printf("[Benchmark] %,d commands in %.1f ms = %,.0f TPS%n",
                totalCommands, elapsedMs, throughput);
    }

    @Test
    void sequencerAssignsMonotonicNumbers() throws IOException {
        Path journalFile = tempDir.resolve("seq-test.journal");

        DisruptorConfig config = new DisruptorConfig(
                journalFile, 1024, new YieldingWaitStrategy(), 1024 * 1024);
        config.start();

        SequencerService sequencer = config.getSequencerService();

        OrderCommand cmd = new OrderCommand();
        cmd.tradingPair = "ETH_USDT";
        cmd.userId = "user-1";
        cmd.type = OrderType.LIMIT;
        cmd.side = OrderSide.BUY;
        cmd.price = 3000_00000000L;
        cmd.quantity = 10_00000000L;

        long seq1 = sequencer.submitOrder(cmd);
        cmd.orderId = "ord-2";
        long seq2 = sequencer.submitOrder(cmd);
        cmd.orderId = "ord-3";
        long seq3 = sequencer.submitOrder(cmd);

        assertTrue(seq1 < seq2, "Sequences must be monotonically increasing");
        assertTrue(seq2 < seq3, "Sequences must be monotonically increasing");
        assertEquals(1, seq2 - seq1, "Sequences must be consecutive");
        assertEquals(1, seq3 - seq2, "Sequences must be consecutive");

        config.shutdown();
    }
}

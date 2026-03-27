package exchangecore.journal;

import exchangecore.disruptor.ExchangeEvent;
import exchangecore.domain.OrderCommand;
import exchangecore.domain.OrderSide;
import exchangecore.domain.OrderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JournalWriterTest {

    @TempDir
    Path tempDir;

    private OrderCommand createCommand(long seq) {
        OrderCommand cmd = new OrderCommand();
        cmd.sequenceNumber = seq;
        cmd.timestamp = System.nanoTime();
        cmd.tradingPair = "BTC_USDT";
        cmd.userId = "user-" + seq;
        cmd.orderId = "order-" + seq;
        cmd.type = OrderType.LIMIT;
        cmd.side = (seq % 2 == 0) ? OrderSide.BUY : OrderSide.SELL;
        cmd.price = 65000_00000000L + seq;
        cmd.quantity = 1_00000000L;
        return cmd;
    }

    @Test
    void writesAndReadsBackRecords() throws IOException {
        Path journalFile = tempDir.resolve("test.journal");

        int recordCount = 100;

        // Write records via JournalWriter.onEvent()
        try (var writer = createWriter(journalFile)) {
            for (int i = 0; i < recordCount; i++) {
                ExchangeEvent event = ExchangeEvent.FACTORY.newInstance();
                OrderCommand cmd = createCommand(i + 1);
                copyTo(cmd, event.getOrderCommand());

                boolean endOfBatch = (i == recordCount - 1);
                writer.onEvent(event, i, endOfBatch);
            }

            assertEquals(recordCount, writer.getRecordCount());
            assertTrue(writer.getWritePosition() > 0);
        }

        // Read them back
        List<Long> sequences = new ArrayList<>();
        long count = JournalWriter.readAll(journalFile, (cmd, index) -> {
            sequences.add(cmd.sequenceNumber);
        });

        assertEquals(recordCount, count);

        // Verify monotonic sequence order
        for (int i = 0; i < recordCount; i++) {
            assertEquals(i + 1, sequences.get(i));
        }
    }

    @Test
    void readAllOnEmptyJournal() throws IOException {
        Path journalFile = tempDir.resolve("empty.journal");

        // Create a writer and close immediately (writes no records)
        try (var writer = createWriter(journalFile)) {
            assertEquals(0, writer.getRecordCount());
        }

        long count = JournalWriter.readAll(journalFile, (cmd, index) -> {
            fail("Should not read any records from an empty journal");
        });

        assertEquals(0, count);
    }

    @Test
    void verifyDataIntegrity() throws IOException {
        Path journalFile = tempDir.resolve("integrity.journal");

        try (var writer = createWriter(journalFile)) {
            ExchangeEvent event = ExchangeEvent.FACTORY.newInstance();
            OrderCommand cmd = new OrderCommand();
            cmd.sequenceNumber = 42L;
            cmd.timestamp = 999L;
            cmd.tradingPair = "ETH_BTC";
            cmd.userId = "alice";
            cmd.orderId = "order-xyz";
            cmd.type = OrderType.MARKET;
            cmd.side = OrderSide.SELL;
            cmd.price = 0L;
            cmd.quantity = 200_00000000L;
            copyTo(cmd, event.getOrderCommand());

            writer.onEvent(event, 0, true);
        }

        JournalWriter.readAll(journalFile, (decoded, index) -> {
            assertEquals(42L, decoded.sequenceNumber);
            assertEquals(999L, decoded.timestamp);
            assertEquals("ETH_BTC", decoded.tradingPair);
            assertEquals("alice", decoded.userId);
            assertEquals("order-xyz", decoded.orderId);
            assertEquals(OrderType.MARKET, decoded.type);
            assertEquals(OrderSide.SELL, decoded.side);
            assertEquals(0L, decoded.price);
            assertEquals(200_00000000L, decoded.quantity);
        });
    }

    private JournalWriter createWriter(Path path) throws IOException {
        // Use a small file size (1 MB) for tests
        return new JournalWriter(path, 1024 * 1024);
    }

    private void copyTo(OrderCommand src, OrderCommand dest) {
        dest.sequenceNumber = src.sequenceNumber;
        dest.timestamp = src.timestamp;
        dest.tradingPair = src.tradingPair;
        dest.userId = src.userId;
        dest.orderId = src.orderId;
        dest.type = src.type;
        dest.side = src.side;
        dest.price = src.price;
        dest.quantity = src.quantity;
    }
}

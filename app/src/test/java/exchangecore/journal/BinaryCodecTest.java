package exchangecore.journal;

import exchangecore.domain.OrderCommand;
import exchangecore.domain.OrderSide;
import exchangecore.domain.OrderType;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class BinaryCodecTest {

    private OrderCommand createLimitBuy() {
        OrderCommand cmd = new OrderCommand();
        cmd.sequenceNumber = 1001L;
        cmd.timestamp = 123456789L;
        cmd.tradingPair = "BTC_USDT";
        cmd.userId = "user-001";
        cmd.orderId = "ord-abc-123";
        cmd.type = OrderType.LIMIT;
        cmd.side = OrderSide.BUY;
        cmd.price = 6500000000000L; // 65000.00 * 10^8
        cmd.quantity = 50000000L;   // 0.5 * 10^8
        return cmd;
    }

    @Test
    void roundTripLimitBuy() {
        OrderCommand original = createLimitBuy();
        ByteBuffer buffer = ByteBuffer.allocate(BinaryCodec.MAX_RECORD_SIZE);

        int bytesWritten = BinaryCodec.encode(original, buffer);
        assertTrue(bytesWritten > 0);

        buffer.flip();

        OrderCommand decoded = new OrderCommand();
        int bytesRead = BinaryCodec.decode(buffer, decoded);

        assertEquals(bytesWritten, bytesRead);
        assertEquals(original.sequenceNumber, decoded.sequenceNumber);
        assertEquals(original.timestamp, decoded.timestamp);
        assertEquals(original.tradingPair, decoded.tradingPair);
        assertEquals(original.userId, decoded.userId);
        assertEquals(original.orderId, decoded.orderId);
        assertEquals(original.type, decoded.type);
        assertEquals(original.side, decoded.side);
        assertEquals(original.price, decoded.price);
        assertEquals(original.quantity, decoded.quantity);
    }

    @Test
    void roundTripCancelOrder() {
        OrderCommand cmd = new OrderCommand();
        cmd.sequenceNumber = 2002L;
        cmd.timestamp = 999999999L;
        cmd.tradingPair = "ETH_USDT";
        cmd.userId = "user-002";
        cmd.orderId = "ord-cancel-456";
        cmd.type = OrderType.CANCEL;
        cmd.side = null;  // Cancel has no side
        cmd.price = 0L;   // Cancel has no price
        cmd.quantity = 0L;

        ByteBuffer buffer = ByteBuffer.allocate(BinaryCodec.MAX_RECORD_SIZE);
        BinaryCodec.encode(cmd, buffer);
        buffer.flip();

        OrderCommand decoded = new OrderCommand();
        BinaryCodec.decode(buffer, decoded);

        assertEquals(cmd.sequenceNumber, decoded.sequenceNumber);
        assertEquals(cmd.type, decoded.type);
        assertNull(decoded.side);
        assertEquals(0L, decoded.price);
        assertEquals(cmd.orderId, decoded.orderId);
    }

    @Test
    void crc32CorruptionDetected() {
        OrderCommand cmd = createLimitBuy();
        ByteBuffer buffer = ByteBuffer.allocate(BinaryCodec.MAX_RECORD_SIZE);
        int written = BinaryCodec.encode(cmd, buffer);

        // Corrupt a byte in the middle of the record
        int corruptPos = 10;
        byte original = buffer.get(corruptPos);
        buffer.put(corruptPos, (byte) (original ^ 0xFF));

        buffer.flip();

        OrderCommand decoded = new OrderCommand();
        assertThrows(IllegalStateException.class, () -> BinaryCodec.decode(buffer, decoded),
                "CRC32 mismatch should throw IllegalStateException");
    }

    @Test
    void multipleSequentialRecords() {
        ByteBuffer buffer = ByteBuffer.allocate(BinaryCodec.MAX_RECORD_SIZE * 5);

        // Write 5 records
        for (int i = 0; i < 5; i++) {
            OrderCommand cmd = createLimitBuy();
            cmd.sequenceNumber = 100 + i;
            cmd.orderId = "order-" + i;
            BinaryCodec.encode(cmd, buffer);
        }

        buffer.flip();

        // Read them back
        OrderCommand decoded = new OrderCommand();
        for (int i = 0; i < 5; i++) {
            decoded.reset();
            BinaryCodec.decode(buffer, decoded);
            assertEquals(100 + i, decoded.sequenceNumber);
            assertEquals("order-" + i, decoded.orderId);
        }
    }

    @Test
    void invalidMagicNumberThrows() {
        ByteBuffer buffer = ByteBuffer.allocate(64);
        buffer.putInt(0xDEADBEEF); // Wrong magic
        buffer.flip();

        OrderCommand decoded = new OrderCommand();
        assertThrows(IllegalStateException.class, () -> BinaryCodec.decode(buffer, decoded));
    }
}

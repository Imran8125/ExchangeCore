package exchangecore.journal;

import exchangecore.domain.OrderCommand;
import exchangecore.domain.OrderSide;
import exchangecore.domain.OrderType;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Zero-allocation binary codec for serializing/deserializing {@link OrderCommand}
 * to/from a {@link ByteBuffer}. Designed for the Write-Ahead Log (journal).
 *
 * <h3>Record Layout</h3>
 * <pre>
 * | Magic (0x45584348) | SeqNum (8) | Timestamp (8) | Type (1) | Side (1) |
 * | Price (8) | Quantity (8) | TradingPair len (2) + bytes |
 * | UserId len (2) + bytes | OrderId len (2) + bytes | CRC32 (4) |
 * </pre>
 *
 * All multi-byte integers use {@link ByteOrder#LITTLE_ENDIAN} for native x86 alignment.
 * String fields are length-prefixed (2-byte unsigned short + UTF-8 bytes).
 * The CRC32 checksum covers everything from Magic through the last string byte.
 */
public final class BinaryCodec {

    /** Magic number: ASCII 'EXCH' = 0x45584348 */
    public static final int MAGIC = 0x45584348;

    /** Fixed portion: magic(4) + seq(8) + timestamp(8) + type(1) + side(1) + price(8) + qty(8) = 38 bytes */
    public static final int FIXED_HEADER_SIZE = 38;

    /** CRC32 trailer size: 4 bytes */
    public static final int CRC32_SIZE = 4;

    /** Max string length for any single field (trading pair, userId, orderId) */
    public static final int MAX_STRING_LEN = 256;

    /** Conservative max record size: header + 3 strings * (2 + 256) + CRC32 */
    public static final int MAX_RECORD_SIZE = FIXED_HEADER_SIZE + 3 * (2 + MAX_STRING_LEN) + CRC32_SIZE;

    // Thread-local CRC32 to avoid allocation per encode/decode
    private static final ThreadLocal<CRC32> CRC = ThreadLocal.withInitial(CRC32::new);

    // Thread-local scratch buffer for CRC computation
    private static final ThreadLocal<byte[]> SCRATCH = ThreadLocal.withInitial(() -> new byte[MAX_RECORD_SIZE]);

    private BinaryCodec() {
        // utility class
    }

    /**
     * Encodes an {@link OrderCommand} into the given ByteBuffer at its current position.
     * Advances the buffer position by the record size.
     *
     * @param cmd  the command to encode
     * @param dest the destination buffer (must have enough remaining capacity)
     * @return the number of bytes written
     */
    public static int encode(OrderCommand cmd, ByteBuffer dest) {
        dest.order(ByteOrder.LITTLE_ENDIAN);

        int startPos = dest.position();

        // --- Fixed header ---
        dest.putInt(MAGIC);
        dest.putLong(cmd.sequenceNumber);
        dest.putLong(cmd.timestamp);
        dest.put(encodeOrderType(cmd.type));
        dest.put(encodeOrderSide(cmd.side));
        dest.putLong(cmd.price);
        dest.putLong(cmd.quantity);

        // --- Variable-length strings ---
        writeString(dest, cmd.tradingPair);
        writeString(dest, cmd.userId);
        writeString(dest, cmd.orderId);

        int payloadEnd = dest.position();
        int payloadLen = payloadEnd - startPos;

        // --- CRC32 checksum over the entire payload ---
        CRC32 crc = CRC.get();
        crc.reset();

        // Read back the written bytes for CRC computation
        byte[] scratch = SCRATCH.get();
        int savedPos = dest.position();
        dest.position(startPos);
        dest.get(scratch, 0, payloadLen);
        dest.position(savedPos);

        crc.update(scratch, 0, payloadLen);
        dest.putInt((int) crc.getValue());

        return dest.position() - startPos;
    }

    /**
     * Decodes an {@link OrderCommand} from the given ByteBuffer at its current position.
     * Populates the mutable target object (zero-allocation).
     *
     * @param src    the source buffer
     * @param target the target OrderCommand to populate
     * @return the number of bytes read
     * @throws IllegalStateException if the magic number or CRC32 checksum is invalid
     */
    public static int decode(ByteBuffer src, OrderCommand target) {
        src.order(ByteOrder.LITTLE_ENDIAN);

        int startPos = src.position();

        // --- Magic validation ---
        int magic = src.getInt();
        if (magic != MAGIC) {
            throw new IllegalStateException(
                    "Invalid journal record: expected magic 0x" + Integer.toHexString(MAGIC)
                            + " but got 0x" + Integer.toHexString(magic));
        }

        // --- Fixed header ---
        target.sequenceNumber = src.getLong();
        target.timestamp = src.getLong();
        target.type = decodeOrderType(src.get());
        target.side = decodeOrderSide(src.get());
        target.price = src.getLong();
        target.quantity = src.getLong();

        // --- Variable-length strings ---
        target.tradingPair = readString(src);
        target.userId = readString(src);
        target.orderId = readString(src);

        int payloadEnd = src.position();
        int payloadLen = payloadEnd - startPos;

        // --- CRC32 verification ---
        int storedCrc = src.getInt();

        CRC32 crc = CRC.get();
        crc.reset();

        byte[] scratch = SCRATCH.get();
        int savedPos = src.position();
        src.position(startPos);
        src.get(scratch, 0, payloadLen);
        src.position(savedPos);

        crc.update(scratch, 0, payloadLen);
        int computedCrc = (int) crc.getValue();

        if (storedCrc != computedCrc) {
            throw new IllegalStateException(
                    "CRC32 mismatch: stored=0x" + Integer.toHexString(storedCrc)
                            + " computed=0x" + Integer.toHexString(computedCrc));
        }

        return src.position() - startPos;
    }

    // --- Helpers ---

    private static void writeString(ByteBuffer dest, String value) {
        if (value == null) {
            dest.putShort((short) 0);
        } else {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            dest.putShort((short) bytes.length);
            dest.put(bytes);
        }
    }

    private static String readString(ByteBuffer src) {
        int len = Short.toUnsignedInt(src.getShort());
        if (len == 0) {
            return null;
        }
        byte[] bytes = new byte[len];
        src.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte encodeOrderType(OrderType type) {
        if (type == null) return 0;
        return switch (type) {
            case LIMIT -> 1;
            case MARKET -> 2;
            case CANCEL -> 3;
        };
    }

    private static OrderType decodeOrderType(byte b) {
        return switch (b) {
            case 1 -> OrderType.LIMIT;
            case 2 -> OrderType.MARKET;
            case 3 -> OrderType.CANCEL;
            default -> null;
        };
    }

    private static byte encodeOrderSide(OrderSide side) {
        if (side == null) return 0;
        return switch (side) {
            case BUY -> 1;
            case SELL -> 2;
        };
    }

    private static OrderSide decodeOrderSide(byte b) {
        return switch (b) {
            case 1 -> OrderSide.BUY;
            case 2 -> OrderSide.SELL;
            default -> null;
        };
    }
}

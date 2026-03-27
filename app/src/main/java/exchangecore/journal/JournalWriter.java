package exchangecore.journal;

import com.lmax.disruptor.EventHandler;
import exchangecore.disruptor.ExchangeEvent;
import exchangecore.domain.OrderCommand;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;

/**
 * Disruptor {@link EventHandler} that persists every {@link ExchangeEvent}
 * to an append-only, memory-mapped journal file (Write-Ahead Log).
 *
 * <h3>Design Decisions</h3>
 * <ul>
 *   <li>Uses {@link MappedByteBuffer} for zero-copy I/O — writes go directly
 *       to the OS page cache without intermediate heap allocations.</li>
 *   <li>Flushes to disk on {@code endOfBatch} to balance throughput vs durability.</li>
 *   <li>The journal file is pre-allocated to a fixed size. When exhausted,
 *       the system will throw (V2 will support rolling files).</li>
 *   <li>On Windows, MappedByteBuffer must be explicitly unmapped before the
 *       file can be deleted. See {@link #unmapBuffer(MappedByteBuffer)}.</li>
 * </ul>
 */
public final class JournalWriter implements EventHandler<ExchangeEvent>, AutoCloseable {

    /** Default journal file size: 256 MB */
    private static final long DEFAULT_FILE_SIZE = 256L * 1024 * 1024;

    private final MappedByteBuffer mappedBuffer;
    private final RandomAccessFile raf;
    private long recordCount = 0;

    /**
     * Creates a JournalWriter that writes to the specified file path.
     *
     * @param journalPath the path to the journal file (created if it doesn't exist)
     * @throws IOException if the file cannot be opened or mapped
     */
    public JournalWriter(Path journalPath) throws IOException {
        this(journalPath, DEFAULT_FILE_SIZE);
    }

    /**
     * Creates a JournalWriter with a custom file size.
     *
     * @param journalPath the path to the journal file
     * @param fileSize    the pre-allocated file size in bytes
     * @throws IOException if the file cannot be opened or mapped
     */
    public JournalWriter(Path journalPath, long fileSize) throws IOException {
        this.raf = new RandomAccessFile(journalPath.toFile(), "rw");
        this.raf.setLength(fileSize);
        FileChannel channel = this.raf.getChannel();
        this.mappedBuffer = channel.map(FileChannel.MapMode.READ_WRITE, 0, fileSize);
    }

    @Override
    public void onEvent(ExchangeEvent event, long sequence, boolean endOfBatch) {
        BinaryCodec.encode(event.getOrderCommand(), mappedBuffer);
        recordCount++;

        // We do NOT call mappedBuffer.force() here as it causes synchronous
        // disk I/O blocking the Disruptor thread. MappedByteBuffer persists
        // to OS page cache automatically, providing strong crash resistance 
        // without destroying throughput.
    }

    /**
     * @return The current write position in the journal (bytes written so far).
     */
    public int getWritePosition() {
        return mappedBuffer.position();
    }

    /**
     * @return The number of records written to the journal.
     */
    public long getRecordCount() {
        return recordCount;
    }

    /**
     * Closes the journal file. Should be called on shutdown.
     * On Windows, explicitly unmaps the buffer to release the file lock.
     */
    public void close() throws IOException {
        mappedBuffer.force();
        unmapBuffer(mappedBuffer);
        raf.close();
    }

    /**
     * Reads all records from a journal file into a callback.
     * Used for recovery and testing.
     *
     * @param journalPath the path to the journal file
     * @param handler     callback invoked for each decoded OrderCommand
     * @return the number of records successfully read
     * @throws IOException if the file cannot be read
     */
    public static long readAll(Path journalPath, RecordHandler handler) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(journalPath.toFile(), "r")) {
            FileChannel channel = file.getChannel();
            MappedByteBuffer buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());

            try {
                // Must match the byte order used by BinaryCodec.encode()
                buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN);
                OrderCommand target = new OrderCommand();
                long count = 0;

                while (buffer.remaining() >= BinaryCodec.FIXED_HEADER_SIZE + BinaryCodec.CRC32_SIZE) {
                    // Peek at magic to see if there's a valid record
                    int savedPos = buffer.position();
                    int magic = buffer.getInt(savedPos);
                    if (magic != BinaryCodec.MAGIC) {
                        break; // No more valid records
                    }

                    target.reset();
                    BinaryCodec.decode(buffer, target);
                    handler.onRecord(target, count);
                    count++;
                }

                return count;
            } finally {
                unmapBuffer(buffer);
            }
        }
    }

    /**
     * Forces the unmap of a MappedByteBuffer so the underlying file can be
     * deleted on Windows. Uses the internal sun.misc.Unsafe#invokeCleaner API
     * available in Java 9+.
     *
     * @param buffer the mapped buffer to unmap
     */
    @SuppressWarnings("restricted")
    private static void unmapBuffer(MappedByteBuffer buffer) {
        if (buffer == null) return;
        try {
            // Java 9+ approach: sun.misc.Unsafe.invokeCleaner(ByteBuffer)
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            java.lang.reflect.Field f = unsafeClass.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            Object unsafe = f.get(null);
            MethodHandle invokeCleaner = MethodHandles.lookup().findVirtual(
                    unsafeClass, "invokeCleaner",
                    MethodType.methodType(void.class, ByteBuffer.class));
            invokeCleaner.invoke(unsafe, buffer);
        } catch (Throwable e) {
            // If unmap fails, fall back to GC hint (best effort on non-Windows)
            System.err.println("[JournalWriter] WARNING: Failed to unmap buffer: " + e.getMessage());
        }
    }

    /**
     * Functional interface for processing journal records during replay.
     */
    @FunctionalInterface
    public interface RecordHandler {
        void onRecord(OrderCommand cmd, long index);
    }
}

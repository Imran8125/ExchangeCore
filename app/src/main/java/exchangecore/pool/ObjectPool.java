package exchangecore.pool;

import java.util.function.Supplier;

/**
 * A rudimentary zero-allocation object pool using an array ring buffer.
 * It is expected that the caller runs on a single thread (ExchangeCore thread)
 * so this implementation is intentionally not thread-safe and lock-free.
 */
public final class ObjectPool<T> {
    private final T[] elements;
    private final int mask;
    private int takeIndex = 0;
    private int putIndex = 0;

    @SuppressWarnings("unchecked")
    public ObjectPool(int capacity, Supplier<T> factory) {
        // Ensure capacity is a power of 2 for fast masking
        if (Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("Capacity must be a power of 2");
        }
        this.mask = capacity - 1;
        this.elements = (T[]) new Object[capacity];

        for (int i = 0; i < capacity; i++) {
            elements[i] = factory.get();
            putIndex++;
        }
    }

    /**
     * Leases an object from the pool.
     */
    public T borrow() {
        if (takeIndex == putIndex) {
            throw new IllegalStateException("Object pool exhausted!");
        }
        T element = elements[takeIndex & mask];
        takeIndex++;
        return element;
    }

    /**
     * Returns an object back to the pool to be recycled.
     * The caller MUST have called 'reset()' on the object.
     */
    public void release(T element) {
        elements[putIndex & mask] = element;
        putIndex++;
    }
}

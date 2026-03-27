package exchangecore.engine;

import exchangecore.domain.Order;
import exchangecore.pool.ObjectPool;

public class BenchmarkDemo {

    public static void main(String[] args) {
        // A simple loop running enough times to trigger GC if allocations exist.
        // We will run this with `-XX:+PrintGC` or connect a profiler in the future.

        System.out.println("Starting allocation test...");
        
        ObjectPool<Order> pool = new ObjectPool<>(1024, Order::new);
        
        long startTime = System.nanoTime();
        
        for (int i = 0; i < 10_000_000; i++) {
            Order o = pool.borrow();
            o.sequenceNumber = i;
            o.reset();
            pool.release(o);
        }
        
        long endTime = System.nanoTime();
        
        System.out.println("Completed 10M borrows and releases in: " + (endTime - startTime) / 1_000_000 + "ms");
        System.out.println("If zero GC events occurred, the ObjectPool is zero-allocation.");
    }
}

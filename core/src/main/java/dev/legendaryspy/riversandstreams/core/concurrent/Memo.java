package dev.legendaryspy.riversandstreams.core.concurrent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;

/**
 * Bounded, thread-safe memo of a pure function. Concurrent callers for the same key share one computation; the
 * computation runs outside the lock. Least recently used entries are dropped beyond {@code capacity}, which is safe
 * because values are pure functions of their keys and are simply recomputed.
 *
 * <p>Waiting must only wait. {@code CompletableFuture.join} on a ForkJoinPool worker runs other tasks of that worker
 * meanwhile, and in the game those are chunk tasks that ask this memo for the entry the frame below is still computing:
 * a deadlock.
 */
public final class Memo<K, V> {
    private static final class Slot<V> {
        final CountDownLatch done = new CountDownLatch(1);
        V value;
        Throwable failure;
    }

    private final Function<K, V> compute;
    private final Map<K, Slot<V>> map;

    public Memo(int capacity, Function<K, V> compute) {
        this.compute = compute;
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K, Slot<V>> e) { return size() > capacity; }
        };
    }

    public V get(K key) {
        Slot<V> e;
        boolean mine = false;
        synchronized (map) {
            e = map.get(key);
            if (e == null) { e = new Slot<>(); map.put(key, e); mine = true; }
        }
        if (mine) {
            try {
                e.value = compute.apply(key);
            } catch (Throwable t) {
                e.failure = t;
                synchronized (map) { map.remove(key, e); }
            } finally {
                e.done.countDown();
            }
        } else Parallel.await(e.done);
        if (e.failure != null) throw new IllegalStateException("computation failed for " + key, e.failure);
        return e.value;
    }
}

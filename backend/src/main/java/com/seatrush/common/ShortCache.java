package com.seatrush.common;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Keeps a value for a moment so that a crowd costs one query. One caller loads, the rest wait for it.
 *
 * <p>The wait uses a {@link ReentrantLock} on purpose. {@code ConcurrentHashMap.compute} would hold a monitor during the
 * query, and on Java 21 a virtual thread that blocks on a monitor keeps its carrier thread. With as many waiters as
 * processors, nothing is left to run the thread that would release the database connection, and the server stops for good.
 */
public final class ShortCache<K, V> {
    private record Loaded<V>(long at, V value) {}

    private static final class Slot<V> {
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Loaded<V> loaded;
    }

    private static final int MANY = 1_000;
    private final Map<K, Slot<V>> slots = new ConcurrentHashMap<>();
    private final long ttlNanos;
    private final Function<K, V> loader;

    public ShortCache(long ttlMillis, Function<K, V> loader) {
        this.ttlNanos = ttlMillis * 1_000_000;
        this.loader = loader;
    }

    public V get(K key) {
        if (slots.size() > MANY) {
            slots.values().removeIf(s -> !fresh(s.loaded) && !s.lock.isLocked());
        }
        Slot<V> slot = slots.computeIfAbsent(key, k -> new Slot<>());
        Loaded<V> now = slot.loaded;
        if (fresh(now)) {
            return now.value();
        }
        slot.lock.lock();
        try {
            now = slot.loaded;
            if (!fresh(now)) {
                now = new Loaded<>(System.nanoTime(), loader.apply(key));
                slot.loaded = now;
            }
            return now.value();
        } finally {
            slot.lock.unlock();
        }
    }

    private boolean fresh(Loaded<V> l) {
        return l != null && System.nanoTime() - l.at() < ttlNanos;
    }
}

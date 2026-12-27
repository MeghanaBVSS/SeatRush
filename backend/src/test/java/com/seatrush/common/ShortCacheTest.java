package com.seatrush.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ShortCacheTest {
    /** The failure this guards against froze the whole server: waiters held every carrier thread. */
    @Test
    void aCrowdWaitingForOneSlowLoadDoesNotStopOtherVirtualThreads() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        ShortCache<String, Integer> cache = new ShortCache<>(60_000, k -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return loads.incrementAndGet();
        });
        List<Thread> crowd = new ArrayList<>();
        for (int i = 0; i < Runtime.getRuntime().availableProcessors() * 8; i++) {
            crowd.add(Thread.ofVirtual().start(() -> cache.get("event")));
        }
        Thread.sleep(200);
        CountDownLatch bystander = new CountDownLatch(1);
        Thread.ofVirtual().start(bystander::countDown);
        try {
            assertThat(bystander.await(2, TimeUnit.SECONDS)).as("unrelated work still runs").isTrue();
        } finally {
            release.countDown();
        }
        for (Thread t : crowd) {
            assertThat(t.join(java.time.Duration.ofSeconds(5))).isTrue();
        }
        assertThat(loads).hasValue(1);
    }

    @Test
    void valuesExpireAndAFailedLoadIsNotKept() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ShortCache<String, Integer> cache = new ShortCache<>(50, k -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("database away");
            }
            return calls.get();
        });
        assertThatThrownBy(() -> cache.get("a")).isInstanceOf(IllegalStateException.class);
        assertThat(cache.get("a")).isEqualTo(2);
        assertThat(cache.get("a")).isEqualTo(2);
        Thread.sleep(60);
        assertThat(cache.get("a")).isEqualTo(3);
    }
}

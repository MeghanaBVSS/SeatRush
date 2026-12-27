package com.seatrush.lab;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import org.HdrHistogram.Histogram;
import org.HdrHistogram.Recorder;

/** Counts what the virtual customers saw. Every number comes from a request that was really sent and answered. */
class LabMeter {
    enum Count {
        REQUESTS, HOLDS, SEAT_CONFLICTS, TICKETS, BUYERS, SOLD_OUT, ABANDONED, DECLINED, LATE_PAYMENTS, DUPLICATES_SENT, DUPLICATE_EFFECTS,
        ERRORS, UNFINISHED, HOLDS_DURING_REDIS_FAULT
    }

    record Latency(double p50, double p95, double p99, double max, long count) {
        static Latency of(Histogram h) {
            return new Latency(ms(h.getValueAtPercentile(50)), ms(h.getValueAtPercentile(95)), ms(h.getValueAtPercentile(99)), ms(h.getMaxValue()), h.getTotalCount());
        }

        private static double ms(long micros) {
            return Math.round(micros / 100.0) / 10.0;
        }
    }

    private static final long HIGHEST = 60_000_000; // microseconds
    private final Map<Count, LongAdder> counts = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> errors = new ConcurrentHashMap<>();
    private final Recorder all = new Recorder(HIGHEST, 3);
    private final Histogram total = new Histogram(HIGHEST, 3);
    private final Recorder holds = new Recorder(HIGHEST, 3);
    private final Recorder purchases = new Recorder(HIGHEST, 3);
    private final Recorder queue = new Recorder(HIGHEST, 3);
    private Histogram interval;
    final AtomicInteger present = new AtomicInteger();
    final AtomicInteger inLine = new AtomicInteger();

    void add(Count what, long n) {
        counts.computeIfAbsent(what, k -> new LongAdder()).add(n);
    }

    long get(Count what) {
        LongAdder a = counts.get(what);
        return a == null ? 0 : a.sum();
    }

    void error(String what) {
        add(Count.ERRORS, 1);
        if (errors.size() < 20) {
            errors.computeIfAbsent(what, k -> new LongAdder()).increment();
        }
    }

    void request(long nanos, boolean hold) {
        add(Count.REQUESTS, 1);
        record(all, nanos);
        if (hold) {
            record(holds, nanos);
        }
    }

    void purchase(long nanos) {
        record(purchases, nanos);
    }

    void queued(long nanos) {
        record(queue, nanos);
    }

    private static void record(Recorder r, long nanos) {
        r.recordValue(Math.min(HIGHEST, nanos / 1_000));
    }

    /** Latency since the last call. Called by the sampler only. */
    Latency tick() {
        interval = all.getIntervalHistogram(interval);
        total.add(interval);
        return Latency.of(interval);
    }

    Latency overall() {
        return Latency.of(total);
    }

    Latency holds() {
        return Latency.of(holds.getIntervalHistogram());
    }

    Latency purchases() {
        return Latency.of(purchases.getIntervalHistogram());
    }

    Latency queue() {
        return Latency.of(queue.getIntervalHistogram());
    }

    Map<String, Long> errors() {
        Map<String, Long> out = new TreeMap<>();
        errors.forEach((k, v) -> out.put(k, v.sum()));
        return out;
    }
}

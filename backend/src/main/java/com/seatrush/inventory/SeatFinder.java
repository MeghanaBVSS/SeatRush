package com.seatrush.inventory;

import com.seatrush.events.Event;
import com.seatrush.events.EventService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToDoubleFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Suggests seats for a group. It only reads: the suggestion can be gone a moment later, and the hold decides.
 * Groups sit next to each other whenever any row allows it, and suggestions avoid leaving a single seat behind.
 */
@Service
@RequiredArgsConstructor
public class SeatFinder {
    public enum Kind { BEST_VIEW, BEST_VALUE, LOWEST_PRICE }

    /** {@code view} is 0 to 100, where 100 is the closest and most central seat in the house. */
    public record Option(Kind kind, List<Long> seatIds, int totalCents, boolean together, int view, String section, List<String> rows) {}
    public record Request(int party, Integer maxTotalCents, Integer tierRank, boolean accessible) {}

    record Free(long id, String section, String row, int number, double x, double y, boolean accessible, int priceCents, int tierRank) {}
    record Group(List<Free> seats, double view, int total, boolean orphan, boolean together) {
        double x() {
            return seats.stream().mapToDouble(Free::x).average().orElse(0);
        }

        double y() {
            return seats.stream().mapToDouble(Free::y).average().orElse(0);
        }
    }
    private record Cached(long at, List<Free> seats) {}
    private record Stage(double stageX, double stageY) {}

    private static final long CACHE_MS = 1_000;
    /** A single seat left between a group and its neighbours is hard to sell. Worth this many points of view. */
    private static final double ORPHAN_COST = 6;
    private static final int ANCHORS = 60;

    private final JdbcClient jdbc;
    private final EventService events;
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

    public List<Option> find(UUID eventId, Request request) {
        Event event = events.requireOnSale(eventId);
        Stage stage = jdbc.sql("SELECT stage_x, stage_y FROM venues WHERE id = ?").param(event.getVenueId()).query(Stage.class).single();
        return options(free(eventId), stage.stageX(), stage.stageY(), new Request(Math.min(request.party(), event.getMaxSeatsPerOrder()),
                request.maxTotalCents(), request.tierRank(), request.accessible()));
    }

    private List<Free> free(UUID eventId) {
        return cache.compute(eventId, (id, c) -> c != null && System.currentTimeMillis() - c.at() < CACHE_MS ? c
                : new Cached(System.currentTimeMillis(), jdbc.sql("""
                        SELECT es.id, s.name AS section, vs.row_label AS row, vs.seat_number AS number, vs.x, vs.y, vs.accessible,
                               tier_price(t.id, t.price_cents) AS price_cents, t.price_rank AS tier_rank
                        FROM event_seats es JOIN venue_seats vs ON vs.id = es.venue_seat_id JOIN venue_sections s ON s.id = vs.section_id
                        JOIN price_tiers t ON t.id = es.tier_id WHERE es.event_id = ? AND es.status = 'AVAILABLE'""")
                        .param(id).query(Free.class).list())).seats();
    }

    static List<Option> options(List<Free> all, double stageX, double stageY, Request q) {
        double furthest = all.stream().mapToDouble(s -> distance(s, stageX, stageY)).max().orElse(1);
        double nearest = all.stream().mapToDouble(s -> distance(s, stageX, stageY)).min().orElse(0);
        ToDoubleFunction<Free> view = s -> 100 * (1 - (distance(s, stageX, stageY) - nearest) / Math.max(1, furthest - nearest));
        List<Free> pool = all.stream()
                .filter(s -> q.tierRank() == null || s.tierRank() == q.tierRank())
                // Wheelchair spaces are only offered to people who ask for one.
                .filter(s -> q.accessible() || !s.accessible()).toList();
        List<Group> groups = windows(pool, all, q.party(), view).stream().filter(g -> allowed(g, q)).toList();
        if (groups.isEmpty()) {
            groups = split(pool, all, q, view);
        }
        if (groups.isEmpty()) {
            return List.of();
        }
        int dearest = groups.stream().mapToInt(Group::total).max().orElse(1);
        Map<List<Long>, Option> found = new LinkedHashMap<>();
        add(found, Kind.BEST_VIEW, groups, g -> g.view() - cost(g));
        add(found, Kind.BEST_VALUE, groups, g -> g.view() - cost(g) - 90.0 * g.total() / dearest);
        add(found, Kind.LOWEST_PRICE, groups, g -> -g.total() + (g.view() - cost(g)) / 1_000);
        return List.copyOf(found.values());
    }

    private static double cost(Group g) {
        return g.orphan() ? ORPHAN_COST : 0;
    }

    private static boolean allowed(Group g, Request q) {
        return (q.maxTotalCents() == null || g.total() <= q.maxTotalCents()) && (!q.accessible() || g.seats().stream().anyMatch(Free::accessible));
    }

    private static void add(Map<List<Long>, Option> found, Kind kind, List<Group> groups, ToDoubleFunction<Group> score) {
        Group best = groups.stream().max(Comparator.comparingDouble(score)).orElseThrow();
        List<Long> ids = best.seats().stream().map(Free::id).sorted().toList();
        found.putIfAbsent(ids, new Option(kind, ids, best.total(), best.together(), (int) Math.round(best.view()), best.seats().getFirst().section(),
                best.seats().stream().map(Free::row).distinct().toList()));
    }

    /** Every run of {@code size} neighbouring free seats. {@code all} decides what counts as a seat left alone. */
    private static List<Group> windows(List<Free> pool, List<Free> all, int size, ToDoubleFunction<Free> view) {
        java.util.Set<String> free = new java.util.HashSet<>();
        all.forEach(s -> free.add(place(s, 0)));
        Map<String, List<Free>> rows = new HashMap<>();
        pool.forEach(s -> rows.computeIfAbsent(s.section() + "/" + s.row(), k -> new ArrayList<>()).add(s));
        List<Group> groups = new ArrayList<>();
        for (List<Free> row : rows.values()) {
            row.sort(Comparator.comparingInt(Free::number));
            for (int i = 0; i + size <= row.size(); i++) {
                Free first = row.get(i);
                Free last = row.get(i + size - 1);
                if (last.number() - first.number() != size - 1) {
                    continue;
                }
                boolean orphan = free.contains(place(first, -1)) && !free.contains(place(first, -2))
                        || free.contains(place(last, 1)) && !free.contains(place(last, 2));
                groups.add(group(List.copyOf(row.subList(i, i + size)), view, orphan, true));
            }
        }
        return groups;
    }

    /** No row fits everybody: two parts that are each together and as close to each other as possible. */
    private static List<Group> split(List<Free> pool, List<Free> all, Request q, ToDoubleFunction<Free> view) {
        List<Group> result = new ArrayList<>();
        for (int large = q.party() - 1; large >= (q.party() + 1) / 2 && result.isEmpty(); large--) {
            List<Group> anchors = windows(pool, all, large, view).stream().sorted(Comparator.comparingDouble(Group::view).reversed()).limit(ANCHORS).toList();
            List<Group> others = windows(pool, all, q.party() - large, view);
            for (Group a : anchors) {
                others.stream().filter(b -> b.seats().stream().noneMatch(a.seats()::contains))
                        .min(Comparator.comparingDouble(b -> Math.hypot(b.x() - a.x(), b.y() - a.y())))
                        .ifPresent(b -> {
                            List<Free> both = new ArrayList<>(a.seats());
                            both.addAll(b.seats());
                            Group joined = group(both, view, a.orphan() || b.orphan(), false);
                            if (allowed(joined, q)) {
                                result.add(new Group(joined.seats(), joined.view() - Math.hypot(b.x() - a.x(), b.y() - a.y()) / 10, joined.total(), joined.orphan(), false));
                            }
                        });
            }
        }
        return result;
    }

    private static Group group(List<Free> seats, ToDoubleFunction<Free> view, boolean orphan, boolean together) {
        return new Group(seats, seats.stream().mapToDouble(view).average().orElse(0), seats.stream().mapToInt(Free::priceCents).sum(), orphan, together);
    }

    private static String place(Free s, int offset) {
        return s.section() + "/" + s.row() + "/" + (s.number() + offset);
    }

    /** Being off centre costs more than being further back. */
    private static double distance(Free s, double stageX, double stageY) {
        return Math.hypot((s.x() - stageX) * 1.25, s.y() - stageY);
    }
}

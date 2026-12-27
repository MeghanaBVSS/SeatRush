package com.seatrush.inventory;

import com.seatrush.common.ApiException;
import com.seatrush.events.Event;
import com.seatrush.events.EventService;
import com.seatrush.events.EventStatus;
import com.seatrush.events.EventViews;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SeatMapService {
    public record Stage(String path, String label, int x, int y) {}

    public record Section(String code, String name, int tierRank, String outline, int labelX, int labelY) {}

    /** Short field names: a map can hold a thousand seats. {@code t} is the tier rank, {@code a} wheelchair accessible. */
    public record Seat(long id, String s, String r, int n, BigDecimal x, BigDecimal y, int t, boolean a) {}

    public record SeatMap(UUID eventId, int width, int height, Stage stage, List<Section> sections, List<Seat> seats,
                          List<EventViews.Tier> tiers) {}

    /** Seats missing from the maps are available. */
    public record Availability(List<Long> held, List<Long> booked, List<Long> blocked, int available) {}

    private record VenueRow(int viewWidth, int viewHeight, String stagePath, String stageLabel, int stageX, int stageY) {}

    private record StatusRow(long id, String status) {}

    private record Cached(long at, Availability value) {}

    private static final long AVAILABILITY_TTL_MS = 500;

    private final JdbcClient jdbc;
    private final EventService events;
    private final Map<UUID, Cached> availabilityCache = new ConcurrentHashMap<>();

    public SeatMap map(UUID eventId) {
        Event event = events.require(eventId);
        if (event.getStatus() == EventStatus.DRAFT) {
            throw ApiException.notFound("Event");
        }
        return mapFor(event);
    }

    public SeatMap mapFor(Event event) {
        VenueRow v = jdbc.sql("SELECT view_width, view_height, stage_path, stage_label, stage_x, stage_y FROM venues WHERE id = ?")
                .param(event.getVenueId()).query(VenueRow.class).single();
        List<Section> sections = jdbc.sql("""
                SELECT s.code, s.name, mode() WITHIN GROUP (ORDER BY t.price_rank) AS tier_rank, s.outline, s.label_x, s.label_y
                FROM venue_sections s
                JOIN venue_seats vs ON vs.section_id = s.id
                JOIN event_seats es ON es.venue_seat_id = vs.id AND es.event_id = :event
                JOIN price_tiers t ON t.id = es.tier_id
                GROUP BY s.id ORDER BY s.sort_order""").param("event", event.getId()).query(Section.class).list();
        List<Seat> seats = jdbc.sql("""
                SELECT es.id, s.code AS s, vs.row_label AS r, vs.seat_number AS n, vs.x, vs.y, t.price_rank AS t, vs.accessible AS a
                FROM event_seats es
                JOIN venue_seats vs ON vs.id = es.venue_seat_id
                JOIN venue_sections s ON s.id = vs.section_id
                JOIN price_tiers t ON t.id = es.tier_id
                WHERE es.event_id = ? ORDER BY es.id""").param(event.getId()).query(Seat.class).list();
        return new SeatMap(event.getId(), v.viewWidth(), v.viewHeight(),
                new Stage(v.stagePath(), v.stageLabel(), v.stageX(), v.stageY()), sections, seats, events.tiers(event.getId()));
    }

    /** Cached for half a second per event, so a rush of viewers costs PostgreSQL about two queries a second. */
    public Availability availability(UUID eventId) {
        long now = System.currentTimeMillis();
        Cached cached = availabilityCache.get(eventId);
        if (cached != null && now - cached.at() < AVAILABILITY_TTL_MS) {
            return cached.value();
        }
        return availabilityCache.compute(eventId, (id, c) ->
                c != null && System.currentTimeMillis() - c.at() < AVAILABILITY_TTL_MS
                        ? c : new Cached(System.currentTimeMillis(), load(id))).value();
    }

    private Availability load(UUID eventId) {
        Map<String, List<Long>> byStatus = new HashMap<>();
        jdbc.sql("SELECT id, status FROM event_seats WHERE event_id = ? AND status <> 'AVAILABLE' ORDER BY id")
                .param(eventId).query(StatusRow.class).list()
                .forEach(r -> byStatus.computeIfAbsent(r.status(), k -> new java.util.ArrayList<>()).add(r.id()));
        int available = jdbc.sql("SELECT count(*) FROM event_seats WHERE event_id = ? AND status = 'AVAILABLE'")
                .param(eventId).query(Integer.class).single();
        return new Availability(byStatus.getOrDefault("HELD", List.of()), byStatus.getOrDefault("BOOKED", List.of()),
                byStatus.getOrDefault("BLOCKED", List.of()), available);
    }

    /** Sold out means nothing is free and no hold could still lapse. */
    public boolean soldOut(UUID eventId) {
        Availability a = availability(eventId);
        return a.available() == 0 && a.held().isEmpty();
    }
}

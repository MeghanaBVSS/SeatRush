package com.seatrush.events;

import com.seatrush.common.ApiException;
import com.seatrush.events.EventViews.Card;
import com.seatrush.events.EventViews.Detail;
import com.seatrush.events.EventViews.Page;
import com.seatrush.events.EventViews.Tier;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class EventService {
    private static final String CARD_SELECT = """
            SELECT e.id, e.slug, e.title, e.tagline, e.category, e.image_key, v.name AS venue_name, v.city, v.time_zone, e.starts_at,
                   e.status, e.featured, e.waiting_room, p.min_price_cents, p.max_price_cents, s.seats_total, s.seats_available
            FROM events e
            JOIN venues v ON v.id = e.venue_id
            CROSS JOIN LATERAL (SELECT coalesce(min(price_cents), 0) AS min_price_cents, coalesce(max(price_cents), 0) AS max_price_cents
                                FROM price_tiers t WHERE t.event_id = e.id) p
            CROSS JOIN LATERAL (SELECT count(*) FILTER (WHERE status <> 'BLOCKED') AS seats_total,
                                       count(*) FILTER (WHERE status = 'AVAILABLE') AS seats_available
                                FROM event_seats es WHERE es.event_id = e.id) s
            """;
    /** Sort options are a fixed allow-list; user input never reaches ORDER BY. */
    private static final Map<String, String> SORTS = Map.of(
            "date", "e.starts_at, e.id",
            "price-asc", "p.min_price_cents, e.starts_at, e.id",
            "price-desc", "p.min_price_cents DESC, e.starts_at, e.id",
            "popular", "(s.seats_total - s.seats_available)::numeric / greatest(s.seats_total, 1) DESC, e.starts_at, e.id");

    public record Filter(String query, Category category, String city, Instant from, Instant to, Integer maxPriceCents,
                         Boolean featured, String sort, int page, int size) {}

    private final JdbcClient jdbc;
    private final EventRepository events;

    public Page search(Filter f) {
        StringBuilder where = new StringBuilder(" WHERE e.status IN ('ON_SALE', 'PAUSED') AND e.starts_at > now()");
        Map<String, Object> params = new LinkedHashMap<>();
        if (f.query() != null && !f.query().isBlank()) {
            where.append(" AND (e.title ILIKE :q OR e.tagline ILIKE :q OR v.name ILIKE :q OR v.city ILIKE :q)");
            params.put("q", "%" + f.query().strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (f.category() != null) {
            where.append(" AND e.category = :category");
            params.put("category", f.category().name());
        }
        if (f.city() != null && !f.city().isBlank()) {
            where.append(" AND v.city = :city");
            params.put("city", f.city());
        }
        if (f.from() != null) {
            where.append(" AND e.starts_at >= :from");
            params.put("from", utc(f.from()));
        }
        if (f.to() != null) {
            where.append(" AND e.starts_at < :to");
            params.put("to", utc(f.to()));
        }
        if (f.maxPriceCents() != null) {
            where.append(" AND p.min_price_cents <= :maxPrice");
            params.put("maxPrice", f.maxPriceCents());
        }
        if (Boolean.TRUE.equals(f.featured())) {
            where.append(" AND e.featured");
        }
        String base = CARD_SELECT + where;
        int total = jdbc.sql("SELECT count(*) FROM (" + base + ") x").params(params).query(Integer.class).single();
        String order = SORTS.getOrDefault(f.sort() == null ? "date" : f.sort(), SORTS.get("date"));
        List<Card> items = jdbc.sql(base + " ORDER BY " + order + " LIMIT :limit OFFSET :offset").params(params)
                .param("limit", f.size()).param("offset", f.page() * f.size()).query(Card.class).list();
        return new Page(items, total, f.page(), f.size());
    }

    public List<String> cities() {
        return jdbc.sql("""
                SELECT DISTINCT v.city FROM venues v JOIN events e ON e.venue_id = v.id
                WHERE e.status = 'ON_SALE' AND e.starts_at > now() ORDER BY 1""").query(String.class).list();
    }

    /** Accepts either the id or the slug. Drafts are visible only through the admin API. */
    public Detail detail(String idOrSlug) {
        Card card = jdbc.sql(CARD_SELECT + " WHERE (e.slug = :key OR e.id::text = :key) AND e.status <> 'DRAFT'")
                .param("key", idOrSlug).query(Card.class).optional().orElseThrow(() -> ApiException.notFound("Event"));
        Event e = events.findById(card.id()).orElseThrow();
        String address = jdbc.sql("SELECT address FROM venues WHERE id = ?").param(e.getVenueId()).query(String.class).single();
        return new Detail(card, e.getDescription(), e.getDoorsAt(), e.getDurationMinutes(), e.getAgeLimit(),
                e.getMaxSeatsPerOrder(), address, tiers(card.id()));
    }

    public List<Tier> tiers(UUID eventId) {
        return jdbc.sql("""
                SELECT t.id, t.name, t.price_rank AS rank, t.price_cents,
                       count(es.id) FILTER (WHERE es.status = 'AVAILABLE') AS available
                FROM price_tiers t LEFT JOIN event_seats es ON es.tier_id = t.id
                WHERE t.event_id = ? GROUP BY t.id ORDER BY t.price_rank""").param(eventId).query(Tier.class).list();
    }

    public List<Card> allForAdmin() {
        return jdbc.sql(CARD_SELECT + " ORDER BY e.starts_at, e.id").query(Card.class).list();
    }

    public Event require(UUID eventId) {
        return events.findById(eventId).orElseThrow(() -> ApiException.notFound("Event"));
    }

    public Event requireOnSale(UUID eventId) {
        Event event = require(eventId);
        if (event.getStatus() == EventStatus.DRAFT) {
            throw ApiException.notFound("Event");
        }
        if (event.getStatus() != EventStatus.ON_SALE || !event.getStartsAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.CONFLICT, "NOT_ON_SALE", "Tickets for this event are not on sale");
        }
        return event;
    }

    public List<Event> withActiveWaitingRoom() {
        return events.findByWaitingRoomTrueAndStatus(EventStatus.ON_SALE);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}

package com.seatrush.admin;

import com.seatrush.admin.AdminEventService.TierInput;
import com.seatrush.common.ApiException;
import com.seatrush.common.AuditLog;
import com.seatrush.common.TxRunner;
import com.seatrush.events.EventService;
import com.seatrush.inventory.SeatInventory;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Price zones, flash sales, sales insight and door staff: what an organiser changes while an event is on sale. */
@Service
@RequiredArgsConstructor
public class OrganizerService {
    public record SaleInput(@NotNull UUID tierId, @Min(5) @Max(80) int percentOff, @NotNull Instant startsAt, @NotNull @Future Instant endsAt) {}
    public record Sale(UUID id, UUID tierId, String tier, int percentOff, Instant startsAt, Instant endsAt, String state, long seatsSold) {}
    public record Staff(UUID userId, String email, String fullName) {}

    public record SectionHeat(String code, String name, long sold, long held, long blocked, long total, long revenueCents) {}
    public record TierSales(String name, long sold, long total, long revenueCents) {}
    public record DaySales(String day, long seats, long revenueCents) {}
    public record Funnel(long holds, long expired, long paymentsStarted, long paymentsFailed, long bookings, long cancelled, long admitted) {}
    public record Insight(List<SectionHeat> sections, List<TierSales> tiers, List<DaySales> days, Funnel funnel) {}

    private static final int MAX_TIERS = 6;

    private final EventService events;
    private final SeatInventory inventory;
    private final AuditLog audit;
    private final JdbcClient jdbc;
    private final TxRunner tx;

    public UUID addTier(String actor, UUID eventId, TierInput in) {
        return tx.call(() -> {
            String slug = events.require(eventId).getSlug();
            jdbc.sql("SELECT id FROM events WHERE id = ? FOR UPDATE").param(eventId).query(UUID.class).single(); // one new rank at a time
            int rank = jdbc.sql("SELECT coalesce(max(price_rank), 0) + 1 FROM price_tiers WHERE event_id = ?").param(eventId).query(Integer.class).single();
            if (rank > MAX_TIERS) {
                throw ApiException.conflict("TIER_LIMIT", "An event can have up to " + MAX_TIERS + " price zones");
            }
            UUID id = UUID.randomUUID();
            jdbc.sql("INSERT INTO price_tiers (id, event_id, name, price_rank, price_cents) VALUES (?, ?, ?, ?, ?)")
                    .params(id, eventId, in.name(), rank, in.priceCents()).update();
            audit.record(Instant.now(), actor, "PriceZoneAdded", slug, Map.of("tier", in.name(), "priceCents", in.priceCents()));
            return id;
        });
    }

    public int moveSeats(String actor, UUID eventId, List<Long> seatIds, UUID tierId) {
        return tx.call(() -> {
            String tier = requireTier(eventId, tierId);
            int changed = inventory.rezone(eventId, seatIds, tierId);
            audit.record(Instant.now(), actor, "SeatsRezoned", events.require(eventId).getSlug(), Map.of("tier", tier, "seats", changed));
            return changed;
        });
    }

    public List<Sale> sales(UUID eventId) {
        return jdbc.sql("""
                SELECT f.id, f.tier_id, t.name AS tier, f.percent_off, f.starts_at, f.ends_at,
                       CASE WHEN f.ends_at <= now() THEN 'ENDED' WHEN f.starts_at <= now() THEN 'LIVE' ELSE 'SCHEDULED' END AS state,
                       (SELECT count(*) FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id JOIN reservations r ON r.id = b.reservation_id
                        JOIN event_seats es ON es.id = bs.event_seat_id
                        WHERE es.tier_id = f.tier_id AND bs.active AND r.created_at >= f.starts_at AND r.created_at < f.ends_at) AS seats_sold
                FROM flash_sales f JOIN price_tiers t ON t.id = f.tier_id WHERE f.event_id = ? ORDER BY f.starts_at DESC""")
                .param(eventId).query(Sale.class).list();
    }

    public UUID startSale(String actor, UUID eventId, SaleInput in) {
        if (!in.endsAt().isAfter(in.startsAt())) {
            throw ApiException.badRequest("VALIDATION", "The sale must end after it starts");
        }
        UUID id = UUID.randomUUID();
        try {
            tx.run(() -> {
                String tier = requireTier(eventId, in.tierId());
                jdbc.sql("INSERT INTO flash_sales (id, event_id, tier_id, percent_off, starts_at, ends_at) VALUES (?, ?, ?, ?, ?, ?)")
                        .params(id, eventId, in.tierId(), in.percentOff(), in.startsAt().atOffset(ZoneOffset.UTC), in.endsAt().atOffset(ZoneOffset.UTC)).update();
                audit.record(Instant.now(), actor, "FlashSaleCreated", events.require(eventId).getSlug(),
                        Map.of("tier", tier, "percentOff", in.percentOff(), "startsAt", in.startsAt(), "endsAt", in.endsAt()));
            });
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("SALE_OVERLAP", "This price zone already has a sale during that time");
        }
        return id;
    }

    /** Ends a running sale now, or removes one that has not started. Prices already quoted stay as they are. */
    public void endSale(String actor, UUID eventId, UUID saleId) {
        tx.run(() -> {
            int removed = jdbc.sql("DELETE FROM flash_sales WHERE id = ? AND event_id = ? AND starts_at > now()").params(saleId, eventId).update();
            int ended = removed > 0 ? 0 : jdbc.sql("UPDATE flash_sales SET ends_at = now() WHERE id = ? AND event_id = ? AND starts_at < now() AND ends_at > now()")
                    .params(saleId, eventId).update();
            if (removed + ended == 0) {
                throw ApiException.notFound("Running or planned sale");
            }
            audit.record(Instant.now(), actor, "FlashSaleEnded", events.require(eventId).getSlug(), Map.of("saleId", saleId));
        });
    }

    public Insight insight(UUID eventId) {
        events.require(eventId);
        List<SectionHeat> sections = jdbc.sql("""
                SELECT s.code, s.name, count(*) FILTER (WHERE es.status = 'BOOKED') AS sold, count(*) FILTER (WHERE es.status = 'HELD') AS held,
                       count(*) FILTER (WHERE es.status = 'BLOCKED') AS blocked, count(*) AS total, coalesce(sum(bs.price_cents), 0) AS revenue_cents
                FROM event_seats es JOIN venue_seats vs ON vs.id = es.venue_seat_id JOIN venue_sections s ON s.id = vs.section_id
                LEFT JOIN booking_seats bs ON bs.event_seat_id = es.id AND bs.active
                WHERE es.event_id = ? GROUP BY s.id ORDER BY s.sort_order""").param(eventId).query(SectionHeat.class).list();
        List<TierSales> tiers = jdbc.sql("""
                SELECT t.name, count(es.id) FILTER (WHERE es.status = 'BOOKED') AS sold, count(es.id) AS total, coalesce(sum(bs.price_cents), 0) AS revenue_cents
                FROM price_tiers t LEFT JOIN event_seats es ON es.tier_id = t.id LEFT JOIN booking_seats bs ON bs.event_seat_id = es.id AND bs.active
                WHERE t.event_id = ? GROUP BY t.id ORDER BY t.price_rank""").param(eventId).query(TierSales.class).list();
        List<DaySales> days = jdbc.sql("""
                SELECT to_char(d, 'YYYY-MM-DD') AS day, count(bs.id) AS seats, coalesce(sum(bs.price_cents), 0) AS revenue_cents
                FROM generate_series(date_trunc('day', now()) - interval '20 days', date_trunc('day', now()), interval '1 day') d
                LEFT JOIN bookings b ON b.event_id = ? AND b.status = 'CONFIRMED' AND b.created_at >= d AND b.created_at < d + interval '1 day'
                LEFT JOIN booking_seats bs ON bs.booking_id = b.id AND bs.active GROUP BY d ORDER BY d""").param(eventId).query(DaySales.class).list();
        Funnel funnel = jdbc.sql("""
                SELECT (SELECT count(*) FROM reservations WHERE event_id = :e) AS holds,
                       (SELECT count(*) FROM reservations WHERE event_id = :e AND status = 'EXPIRED') AS expired,
                       (SELECT count(DISTINCT p.reservation_id) FROM payments p JOIN reservations r ON r.id = p.reservation_id WHERE r.event_id = :e) AS payments_started,
                       (SELECT count(*) FROM payments p JOIN reservations r ON r.id = p.reservation_id WHERE r.event_id = :e AND p.status = 'FAILED') AS payments_failed,
                       (SELECT count(*) FROM bookings WHERE event_id = :e) AS bookings,
                       (SELECT count(*) FROM bookings WHERE event_id = :e AND status <> 'CONFIRMED') AS cancelled,
                       (SELECT count(*) FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id WHERE b.event_id = :e AND bs.checked_in_at IS NOT NULL) AS admitted""")
                .param("e", eventId).query(Funnel.class).single();
        return new Insight(sections, tiers, days, funnel);
    }

    public List<Staff> staff(UUID venueId) {
        return jdbc.sql("SELECT u.id AS user_id, u.email, u.full_name FROM venue_staff s JOIN users u ON u.id = s.user_id WHERE s.venue_id = ? ORDER BY u.full_name")
                .param(venueId).query(Staff.class).list();
    }

    public void addStaff(String actor, UUID venueId, String email) {
        tx.run(() -> {
            UUID user = jdbc.sql("SELECT id FROM users WHERE email = ?").param(email.strip().toLowerCase(Locale.ROOT)).query(UUID.class).optional()
                    .orElseThrow(() -> ApiException.notFound("SeatRush account with this email"));
            if (jdbc.sql("SELECT 1 FROM venues WHERE id = ?").param(venueId).query(Integer.class).optional().isEmpty()) {
                throw ApiException.notFound("Venue");
            }
            jdbc.sql("INSERT INTO venue_staff (venue_id, user_id) VALUES (?, ?) ON CONFLICT DO NOTHING").params(venueId, user).update();
            audit.record(Instant.now(), actor, "GateStaffAdded", venueId.toString(), Map.of("userId", user));
        });
    }

    public void removeStaff(String actor, UUID venueId, UUID userId) {
        tx.run(() -> {
            jdbc.sql("DELETE FROM venue_staff WHERE venue_id = ? AND user_id = ?").params(venueId, userId).update();
            audit.record(Instant.now(), actor, "GateStaffRemoved", venueId.toString(), Map.of("userId", userId));
        });
    }

    private String requireTier(UUID eventId, UUID tierId) {
        return jdbc.sql("SELECT name FROM price_tiers WHERE id = ? AND event_id = ?").params(tierId, eventId).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Price zone"));
    }
}

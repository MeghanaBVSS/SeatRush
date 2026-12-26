package com.seatrush.admin;

import com.seatrush.bookings.BookingService;
import com.seatrush.common.ApiException;
import com.seatrush.common.AuditLog;
import com.seatrush.common.TxRunner;
import com.seatrush.events.Category;
import com.seatrush.events.Event;
import com.seatrush.events.EventRepository;
import com.seatrush.events.EventService;
import com.seatrush.events.EventStatus;
import com.seatrush.inventory.SeatInventory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.text.Normalizer;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AdminEventService {
    public record TierInput(@NotBlank @Size(max = 40) String name, @Min(50) @Max(5_000_000) int priceCents) {}

    public record EventInput(
            @NotBlank @Size(max = 120) String title,
            @NotBlank @Size(max = 160) String tagline,
            @NotBlank @Size(max = 4000) String description,
            @NotNull Category category,
            @NotNull @Future Instant startsAt,
            @NotNull Instant doorsAt,
            @Min(10) @Max(1440) int durationMinutes,
            @NotBlank @Size(max = 40) String ageLimit,
            @NotBlank @Pattern(regexp = "[a-z0-9-]{1,40}") String imageKey,
            boolean featured,
            boolean waitingRoom,
            @Min(1) @Max(60_000) int admissionRatePerMin,
            @Min(1) @Max(20_000) int maxActiveSessions,
            @Min(1) @Max(10) int maxSeatsPerOrder) {}

    /** Tiers are ordered from the most to the least expensive area of the venue. */
    public record CreateInput(@NotNull UUID venueId, @NotNull @Valid EventInput event,
                              @NotNull @Size(min = 1, max = 4) List<@Valid TierInput> tiers) {}

    private final EventRepository events;
    private final EventService catalogue;
    private final SeatInventory inventory;
    private final BookingService bookings;
    private final AuditLog audit;
    private final JdbcClient jdbc;
    private final TxRunner tx;

    public Event create(String actor, CreateInput in) {
        checkTimes(in.event());
        return tx.call(() -> {
            if (jdbc.sql("SELECT 1 FROM venues WHERE id = ?").param(in.venueId()).query(Integer.class).optional().isEmpty()) {
                throw ApiException.notFound("Venue");
            }
            UUID id = UUID.randomUUID();
            Event e = Event.builder().id(id).venueId(in.venueId()).slug(slug(in.event().title(), id))
                    .status(EventStatus.DRAFT).createdAt(Instant.now()).build();
            copy(in.event(), e);
            events.saveAndFlush(e);
            createInventory(id, in.venueId(), in.tiers());
            audit.record(Instant.now(), actor, "EventCreated", e.getSlug(), Map.of("eventId", id, "title", e.getTitle()));
            return e;
        });
    }

    /** One tier per price area of the venue. Areas beyond the last given tier use that last tier. */
    public void createInventory(UUID eventId, UUID venueId, List<TierInput> tiers) {
        for (int rank = 1; rank <= tiers.size(); rank++) {
            TierInput t = tiers.get(rank - 1);
            jdbc.sql("INSERT INTO price_tiers (id, event_id, name, price_rank, price_cents) VALUES (?, ?, ?, ?, ?)")
                    .params(UUID.randomUUID(), eventId, t.name(), rank, t.priceCents()).update();
        }
        jdbc.sql("""
                INSERT INTO event_seats (event_id, venue_seat_id, tier_id)
                SELECT :event, vs.id, t.id FROM venue_seats vs
                JOIN venue_sections s ON s.id = vs.section_id
                JOIN price_tiers t ON t.event_id = :event AND t.price_rank = least(s.price_rank, :tiers)
                WHERE s.venue_id = :venue ORDER BY s.sort_order, vs.id""")
                .param("event", eventId).param("venue", venueId).param("tiers", tiers.size()).update();
    }

    public Event update(String actor, UUID id, EventInput in) {
        checkTimes(in);
        return tx.call(() -> {
            Event e = catalogue.require(id);
            copy(in, e);
            audit.record(Instant.now(), actor, "EventUpdated", e.getSlug(), Map.of("eventId", id));
            return e;
        });
    }

    public void changeStatus(String actor, UUID id, EventStatus next) {
        tx.run(() -> {
            Event e = catalogue.require(id);
            if (e.getStatus() == EventStatus.CANCELLED || next == EventStatus.DRAFT) {
                throw ApiException.conflict("BAD_TRANSITION", "The event cannot change from " + e.getStatus() + " to " + next);
            }
            audit.record(Instant.now(), actor, "EventStatusChanged", e.getSlug(), Map.of("from", e.getStatus(), "to", next));
            e.setStatus(next);
            e.setUpdatedAt(Instant.now());
        });
        if (next == EventStatus.CANCELLED) {
            bookings.cancelAllForEvent(id); // sales are closed by the committed status, so no new booking can slip in
        }
    }

    /** New prices apply to new reservations. Existing holds and bookings keep the price they were quoted. */
    public void reprice(String actor, UUID eventId, UUID tierId, TierInput in) {
        tx.run(() -> {
            int updated = jdbc.sql("UPDATE price_tiers SET name = ?, price_cents = ? WHERE id = ? AND event_id = ?")
                    .params(in.name(), in.priceCents(), tierId, eventId).update();
            if (updated == 0) {
                throw ApiException.notFound("Price tier");
            }
            audit.record(Instant.now(), actor, "PriceChanged", catalogue.require(eventId).getSlug(),
                    Map.of("tier", in.name(), "priceCents", in.priceCents()));
        });
    }

    public int blockSeats(String actor, UUID eventId, List<Long> seatIds, boolean blocked) {
        return tx.call(() -> {
            int changed = inventory.setBlocked(eventId, seatIds, blocked);
            audit.record(Instant.now(), actor, blocked ? "SeatsBlocked" : "SeatsUnblocked",
                    catalogue.require(eventId).getSlug(), Map.of("seats", changed));
            return changed;
        });
    }

    private static void copy(EventInput in, Event e) {
        e.setTitle(in.title().strip());
        e.setTagline(in.tagline().strip());
        e.setDescription(in.description().strip());
        e.setCategory(in.category());
        e.setStartsAt(in.startsAt());
        e.setDoorsAt(in.doorsAt());
        e.setDurationMinutes(in.durationMinutes());
        e.setAgeLimit(in.ageLimit());
        e.setImageKey(in.imageKey());
        e.setFeatured(in.featured());
        e.setWaitingRoom(in.waitingRoom());
        e.setAdmissionRatePerMin(in.admissionRatePerMin());
        e.setMaxActiveSessions(in.maxActiveSessions());
        e.setMaxSeatsPerOrder(in.maxSeatsPerOrder());
        e.setUpdatedAt(Instant.now());
    }

    private static void checkTimes(EventInput in) {
        if (in.doorsAt().isAfter(in.startsAt())) {
            throw ApiException.badRequest("VALIDATION", "Doors must open before the event starts");
        }
    }

    static String slug(String title, UUID id) {
        String base = Normalizer.normalize(title, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return (base.isEmpty() ? "event" : base) + "-" + id.toString().substring(0, 6);
    }
}

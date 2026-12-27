package com.seatrush.admin;

import com.seatrush.common.AuditLog;
import com.seatrush.common.CurrentUser;
import com.seatrush.events.VenueLayout;
import com.seatrush.events.VenueLayout.Plan;
import com.seatrush.events.VenueService;
import com.seatrush.messaging.Reliability;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Under /api/admin, so SecurityConfig requires the ADMIN role. */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
class OrganizerController {
    record ZoneInput(@NotNull UUID tierId, @NotNull @Size(min = 1, max = 3000) List<@NotNull Long> seatIds) {}
    record PlanInput(@NotNull @Size(min = 1, max = 20) List<@NotNull @Valid Plan> sections) {}
    record BuiltVenueInput(@NotBlank @Size(max = 80) String name, @NotBlank @Size(max = 60) String city, @NotBlank @Size(max = 160) String address,
                           @NotNull ZoneId timeZone, @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid Plan> sections) {}
    record StaffInput(@NotBlank @Email @Size(max = 254) String email) {}

    private final OrganizerService organizer;
    private final VenueService venues;
    private final Reliability reliability;
    private final AuditLog audit;

    /** Draws a venue without saving it, so the builder shows exactly what customers will get. */
    @PostMapping("/venues/preview")
    VenueLayout preview(@Valid @RequestBody PlanInput in) {
        return VenueLayout.custom(in.sections());
    }

    @PostMapping("/venues/custom")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> build(@Valid @RequestBody BuiltVenueInput in) {
        VenueLayout layout = VenueLayout.custom(in.sections());
        UUID id = venues.create(in.name(), in.city(), in.address(), in.timeZone(), "CUSTOM", layout);
        audit.record(Instant.now(), actor(), "VenueCreated", in.name(), Map.of("venueId", id, "seats", layout.seatCount()));
        return Map.of("id", id);
    }

    @GetMapping("/venues/{id}/staff")
    List<OrganizerService.Staff> staff(@PathVariable UUID id) {
        return organizer.staff(id);
    }

    @PostMapping("/venues/{id}/staff")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void addStaff(@PathVariable UUID id, @Valid @RequestBody StaffInput in) {
        organizer.addStaff(actor(), id, in.email());
    }

    @DeleteMapping("/venues/{id}/staff/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeStaff(@PathVariable UUID id, @PathVariable UUID userId) {
        organizer.removeStaff(actor(), id, userId);
    }

    @PostMapping("/events/{id}/tiers")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> addTier(@PathVariable UUID id, @Valid @RequestBody AdminEventService.TierInput in) {
        return Map.of("id", organizer.addTier(actor(), id, in));
    }

    @PostMapping("/events/{id}/seats/zone")
    Map<String, Integer> zone(@PathVariable UUID id, @Valid @RequestBody ZoneInput in) {
        return Map.of("changed", organizer.moveSeats(actor(), id, in.seatIds(), in.tierId()));
    }

    @GetMapping("/events/{id}/flash-sales")
    List<OrganizerService.Sale> sales(@PathVariable UUID id) {
        return organizer.sales(id);
    }

    @PostMapping("/events/{id}/flash-sales")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> startSale(@PathVariable UUID id, @Valid @RequestBody OrganizerService.SaleInput in) {
        return Map.of("id", organizer.startSale(actor(), id, in));
    }

    @DeleteMapping("/events/{id}/flash-sales/{saleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void endSale(@PathVariable UUID id, @PathVariable UUID saleId) {
        organizer.endSale(actor(), id, saleId);
    }

    @GetMapping("/events/{id}/insight")
    OrganizerService.Insight insight(@PathVariable UUID id) {
        return organizer.insight(id);
    }

    @GetMapping("/reliability")
    Reliability.Report reliability() {
        return reliability.report();
    }

    @PostMapping("/outbox/retry")
    Map<String, Integer> retryOutbox() {
        int moved = reliability.retryNow();
        audit.record(Instant.now(), actor(), "OutboxRetried", "outbox", Map.of("events", moved));
        return Map.of("moved", moved);
    }

    @PostMapping("/dead-letters/{id}/replay")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void replay(@PathVariable long id) {
        reliability.replay(id);
        audit.record(Instant.now(), actor(), "DeadLetterReplayed", String.valueOf(id), Map.of());
    }

    @PostMapping("/dead-letters/{id}/discard")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void discard(@PathVariable long id) {
        reliability.discard(id);
        audit.record(Instant.now(), actor(), "DeadLetterDiscarded", String.valueOf(id), Map.of());
    }

    private static String actor() {
        return "admin:" + CurrentUser.id();
    }
}

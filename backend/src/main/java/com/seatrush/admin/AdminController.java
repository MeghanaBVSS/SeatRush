package com.seatrush.admin;

import com.seatrush.analytics.AnalyticsService;
import com.seatrush.common.AuditLog;
import com.seatrush.common.CurrentUser;
import com.seatrush.events.Event;
import com.seatrush.events.EventService;
import com.seatrush.events.EventStatus;
import com.seatrush.events.EventViews;
import com.seatrush.events.VenueLayout;
import com.seatrush.events.VenueService;
import com.seatrush.inventory.SeatMapService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Everything under /api/admin requires the ADMIN role, enforced in SecurityConfig. */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
class AdminController {
    record VenueInput(@NotBlank @Size(max = 80) String name, @NotBlank @Size(max = 60) String city,
                      @NotBlank @Size(max = 160) String address, @NotNull ZoneId timeZone,
                      @NotNull VenueLayout.Kind layout) {}

    record StatusInput(@NotNull EventStatus status) {}

    record BlockInput(@NotNull @Size(min = 1, max = 500) List<@NotNull Long> seatIds, boolean blocked) {}

    record EventForEdit(Event event, List<EventViews.Tier> tiers) {}

    private final AdminEventService admin;
    private final EventService events;
    private final VenueService venues;
    private final SeatMapService maps;
    private final AnalyticsService analytics;
    private final AuditLog audit;

    @GetMapping("/overview")
    AnalyticsService.Overview overview() {
        return analytics.overview();
    }

    @GetMapping("/audit")
    List<AnalyticsService.AuditEntry> audit(@RequestParam(required = false) Long before,
                                            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return analytics.audit(before, limit);
    }

    @GetMapping("/venues")
    List<VenueService.Venue> venues() {
        return venues.list();
    }

    @PostMapping("/venues")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> createVenue(@Valid @RequestBody VenueInput in) {
        UUID id = venues.create(in.name(), in.city(), in.address(), in.timeZone(), in.layout());
        audit.record(Instant.now(), actor(), "VenueCreated", in.name(), Map.of("venueId", id, "layout", in.layout()));
        return Map.of("id", id);
    }

    @GetMapping("/events")
    List<EventViews.Card> events() {
        return events.allForAdmin();
    }

    @GetMapping("/events/{id}")
    EventForEdit event(@PathVariable UUID id) {
        return new EventForEdit(events.require(id), events.tiers(id));
    }

    @GetMapping("/events/{id}/seat-map")
    SeatMapService.SeatMap seatMap(@PathVariable UUID id) {
        return maps.mapFor(events.require(id));
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.CREATED)
    Event create(@Valid @RequestBody AdminEventService.CreateInput in) {
        return admin.create(actor(), in);
    }

    @PutMapping("/events/{id}")
    Event update(@PathVariable UUID id, @Valid @RequestBody AdminEventService.EventInput in) {
        return admin.update(actor(), id, in);
    }

    @PostMapping("/events/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void status(@PathVariable UUID id, @Valid @RequestBody StatusInput in) {
        admin.changeStatus(actor(), id, in.status());
    }

    @PutMapping("/events/{id}/tiers/{tierId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reprice(@PathVariable UUID id, @PathVariable UUID tierId, @Valid @RequestBody AdminEventService.TierInput in) {
        admin.reprice(actor(), id, tierId, in);
    }

    @PostMapping("/events/{id}/seats/block")
    Map<String, Integer> block(@PathVariable UUID id, @Valid @RequestBody BlockInput in) {
        return Map.of("changed", admin.blockSeats(actor(), id, in.seatIds(), in.blocked()));
    }

    private static String actor() {
        return "admin:" + CurrentUser.id();
    }
}

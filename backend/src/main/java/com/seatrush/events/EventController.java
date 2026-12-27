package com.seatrush.events;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
@RequiredArgsConstructor
class EventController {
    private final EventService events;

    @GetMapping
    EventViews.Page search(@RequestParam(required = false) @Size(max = 100) String q,
                           @RequestParam(required = false) Category category,
                           @RequestParam(required = false) String city,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                           @RequestParam(required = false) Integer maxPriceCents,
                           @RequestParam(required = false) Boolean featured,
                           @RequestParam(required = false) Boolean flash,
                           @RequestParam(required = false) @Min(1) @Max(10) Integer seats,
                           @RequestParam(defaultValue = "date") String sort,
                           @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
                           @RequestParam(defaultValue = "12") @Min(1) @Max(48) int size) {
        return events.search(new EventService.Filter(q, category, city, from, to, maxPriceCents, featured, flash, seats, null, sort, page, size));
    }

    @GetMapping("/cities")
    List<String> cities() {
        return events.cities();
    }

    @GetMapping("/{idOrSlug}")
    EventViews.Detail detail(@PathVariable String idOrSlug) {
        return events.detail(idOrSlug);
    }
}

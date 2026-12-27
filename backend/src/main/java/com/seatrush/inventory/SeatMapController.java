package com.seatrush.inventory;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events/{eventId}")
@RequiredArgsConstructor
class SeatMapController {
    private final SeatMapService maps;
    private final SeatFinder finder;

    @GetMapping("/seat-map")
    ResponseEntity<SeatMapService.SeatMap> map(@PathVariable UUID eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(30))).body(maps.map(eventId));
    }

    /** Up to three suggestions for a group: the best view, the best value and the lowest price. */
    @GetMapping("/seat-options")
    ResponseEntity<List<SeatFinder.Option>> options(@PathVariable UUID eventId, @RequestParam @Min(1) @Max(10) int party,
                                                    @RequestParam(required = false) @Min(1) Integer maxTotalCents,
                                                    @RequestParam(required = false) @Min(1) Integer tier,
                                                    @RequestParam(defaultValue = "false") boolean accessible) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(finder.find(eventId, new SeatFinder.Request(party, maxTotalCents, tier, accessible)));
    }

    @GetMapping("/availability")
    ResponseEntity<SeatMapService.Availability> availability(@PathVariable UUID eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(maps.availability(eventId));
    }
}

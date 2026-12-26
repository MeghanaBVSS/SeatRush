package com.seatrush.inventory;

import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events/{eventId}")
@RequiredArgsConstructor
class SeatMapController {
    private final SeatMapService maps;

    @GetMapping("/seat-map")
    ResponseEntity<SeatMapService.SeatMap> map(@PathVariable UUID eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(30))).body(maps.map(eventId));
    }

    @GetMapping("/availability")
    ResponseEntity<SeatMapService.Availability> availability(@PathVariable UUID eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(maps.availability(eventId));
    }
}

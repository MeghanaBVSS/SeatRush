package com.seatrush.events;

import com.seatrush.common.CurrentUser;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/favourites")
@RequiredArgsConstructor
class FavouriteController {
    private final EventService events;

    @GetMapping
    List<UUID> ids() {
        return events.favourites(CurrentUser.id());
    }

    @GetMapping("/events")
    EventViews.Page list() {
        return events.search(new EventService.Filter(null, null, null, null, null, null, null, null, null, CurrentUser.id(), "date", 0, 48));
    }

    @PutMapping("/{eventId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void add(@PathVariable UUID eventId) {
        events.setFavourite(CurrentUser.id(), eventId, true);
    }

    @DeleteMapping("/{eventId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID eventId) {
        events.setFavourite(CurrentUser.id(), eventId, false);
    }
}

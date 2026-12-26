package com.seatrush.waitingroom;

import com.seatrush.common.CurrentUser;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/queue/{eventId}")
@RequiredArgsConstructor
class WaitingRoomController {
    private final WaitingRoomService room;

    @PostMapping
    WaitingRoomService.Status join(@PathVariable UUID eventId) {
        return room.join(eventId, CurrentUser.id());
    }

    @GetMapping
    WaitingRoomService.Status status(@PathVariable UUID eventId) {
        return room.status(eventId, CurrentUser.id());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@PathVariable UUID eventId) {
        room.leave(eventId, CurrentUser.id());
    }
}

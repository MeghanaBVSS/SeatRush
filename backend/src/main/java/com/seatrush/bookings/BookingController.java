package com.seatrush.bookings;

import com.seatrush.common.CurrentUser;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
class BookingController {
    private final BookingService bookings;

    @GetMapping
    List<BookingService.Summary> list() {
        return bookings.list(CurrentUser.id());
    }

    @GetMapping("/{id}")
    BookingService.Detail detail(@PathVariable UUID id) {
        return bookings.detail(CurrentUser.id(), id);
    }

    @PostMapping("/{id}/cancel")
    BookingService.Detail cancel(@PathVariable UUID id) {
        return bookings.cancel(CurrentUser.id(), id);
    }
}

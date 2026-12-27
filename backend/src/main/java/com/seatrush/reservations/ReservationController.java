package com.seatrush.reservations;

import com.seatrush.common.ApiException;
import com.seatrush.common.CurrentUser;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reservations")
@RequiredArgsConstructor
class ReservationController {
    record CreateRequest(@NotNull UUID eventId, @NotNull @Size(min = 1, max = 10) List<@NotNull Long> seatIds,
                         Integer expectedTotalCents) {}

    private final ReservationService reservations;
    private final MeterRegistry metrics;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ReservationService.View create(@Valid @RequestBody CreateRequest body,
                                   @RequestHeader("Idempotency-Key") @Size(min = 8, max = 100) String key,
                                   @RequestHeader(name = "X-Admission-Token", required = false) String admission) {
        Timer.Sample timer = Timer.start(metrics);
        String outcome = "ERROR";
        try {
            var view = reservations.create(CurrentUser.id(), body.eventId(), body.seatIds(), key, admission, body.expectedTotalCents());
            outcome = "HELD";
            return view;
        } catch (ApiException e) {
            outcome = e.getCode();
            throw e;
        } finally {
            timer.stop(Timer.builder("seatrush.hold").description("Seat holds by outcome").tag("outcome", outcome)
                    .publishPercentileHistogram().register(metrics));
        }
    }

    @GetMapping("/{id}")
    ReservationService.View get(@PathVariable UUID id) {
        return reservations.get(CurrentUser.id(), id);
    }

    /** The caller's live hold for an event, or 204, so a refreshed page can resume checkout. */
    @GetMapping
    ResponseEntity<ReservationService.View> active(@RequestParam UUID eventId) {
        return reservations.activeFor(CurrentUser.id(), eventId).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable UUID id) {
        reservations.cancel(CurrentUser.id(), id);
    }
}

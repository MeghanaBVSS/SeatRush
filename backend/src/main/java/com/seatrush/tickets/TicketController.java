package com.seatrush.tickets;

import com.seatrush.bookings.BookingService;
import com.seatrush.bookings.BookingService.Detail;
import com.seatrush.bookings.BookingService.Occasion;
import com.seatrush.bookings.BookingService.Received;
import com.seatrush.bookings.BookingService.Summary;
import com.seatrush.bookings.BookingService.Ticket;
import com.seatrush.common.ApiException;
import com.seatrush.common.CurrentUser;
import com.seatrush.common.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
class TicketController {
    record OfferRequest(@NotBlank @Email @Size(max = 254) String email) {}
    record TokenRequest(@NotBlank @Size(max = 100) String token) {}
    record CodeRequest(@NotBlank @Size(max = 500) String code) {}
    record ScanRequest(@NotNull UUID eventId, @NotBlank @Size(max = 500) String code, @NotNull UUID key) {}

    private final BookingService bookings;
    private final TransferService transfers;
    private final GateService gate;
    private final TicketPdf pdf;
    private final RateLimiter limiter;

    @GetMapping("/tickets/received")
    List<Received> received() {
        return bookings.received(CurrentUser.id());
    }

    @GetMapping("/tickets/{id}")
    Received ticket(@PathVariable UUID id) {
        return bookings.held(CurrentUser.id(), id);
    }

    @GetMapping("/tickets/{id}/pdf")
    ResponseEntity<byte[]> ticketPdf(@PathVariable UUID id) {
        Received r = bookings.held(CurrentUser.id(), id);
        return file(r.event(), List.of(r.ticket()));
    }

    @GetMapping("/bookings/{id}/pdf")
    ResponseEntity<byte[]> bookingPdf(@PathVariable UUID id) {
        Detail d = bookings.detail(CurrentUser.id(), id);
        Summary b = d.booking();
        return file(new Occasion(b.reference(), b.eventSlug(), b.eventTitle(), b.imageKey(), b.startsAt(), b.doorsAt(), b.venueName(),
                b.city(), b.timeZone(), b.venueAddress()), d.tickets());
    }

    private ResponseEntity<byte[]> file(Occasion event, List<Ticket> tickets) {
        List<Ticket> usable = tickets.stream().filter(t -> t.code() != null).toList();
        if (usable.isEmpty()) {
            throw ApiException.conflict("TICKET_CLOSED", "There is no valid ticket to download");
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("seatrush-" + event.reference() + ".pdf").build().toString())
                .body(pdf.render(event, usable));
    }

    @PostMapping("/tickets/{id}/transfer")
    @ResponseStatus(HttpStatus.CREATED)
    TransferService.Offer offer(@PathVariable UUID id, @Valid @RequestBody OfferRequest body) {
        return transfers.offer(CurrentUser.id(), id, body.email());
    }

    @DeleteMapping("/tickets/{id}/transfer")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@PathVariable UUID id) {
        transfers.withdraw(CurrentUser.id(), id);
    }

    /** The secret travels in the body, because addresses end up in access logs. */
    @PostMapping("/transfers/preview")
    TransferService.Preview preview(@Valid @RequestBody TokenRequest body) {
        return transfers.preview(CurrentUser.id(), body.token());
    }

    @PostMapping("/transfers/accept")
    TransferService.Accepted accept(@Valid @RequestBody TokenRequest body) {
        return transfers.accept(CurrentUser.id(), body.token());
    }

    /** Public: the page that opens when a phone camera reads the QR. */
    @PostMapping("/tickets/check")
    GateService.PublicCheck check(@Valid @RequestBody CodeRequest body, HttpServletRequest http) {
        if (limiter.increment("ticket-check:" + http.getRemoteAddr(), Duration.ofMinutes(1)) > 120) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many checks. Wait a minute and try again.");
        }
        return gate.check(body.code());
    }

    @GetMapping("/gate/events")
    List<GateService.GateEvent> gateEvents() {
        return gate.events(CurrentUser.id(), CurrentUser.isAdmin());
    }

    @GetMapping("/gate/events/{id}/log")
    List<GateService.LogEntry> gateLog(@PathVariable UUID id) {
        return gate.log(CurrentUser.id(), CurrentUser.isAdmin(), id);
    }

    @PostMapping("/gate/scan")
    GateService.Scan scan(@Valid @RequestBody ScanRequest body) {
        return gate.scan(CurrentUser.id(), CurrentUser.isAdmin(), body.eventId(), body.code(), body.key());
    }
}

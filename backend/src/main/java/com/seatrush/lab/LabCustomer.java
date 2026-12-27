package com.seatrush.lab;

import com.seatrush.lab.LabMeter.Count;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One virtual customer. It knows only the public HTTP API, like a browser, and has no other way to get a ticket. */
@RequiredArgsConstructor
class LabCustomer implements Runnable {
    record Room(String baseUrl, UUID eventId, List<Long> seats, LabConfig config, HttpClient http, JsonMapper json, LabMeter meter,
                BooleanSupplier redisFault, BooleanSupplier over) {}

    private record Answer(int status, JsonNode body) {
        boolean ok() {
            return status >= 200 && status < 300;
        }

        String text(String field) {
            return body == null || body.get(field) == null || body.get(field).isNull() ? null : body.get(field).asString();
        }
    }

    private enum Style { NORMAL, DECLINED_FIRST, PAYS_LATE, LEAVES }

    private final Room room;
    private final String token;

    @Override
    public void run() {
        LabMeter m = room.meter();
        try {
            pause(ThreadLocalRandom.current().nextLong(room.config().arrivalSeconds() * 1_000L));
            if (room.over().getAsBoolean()) {
                return;
            }
            m.present.incrementAndGet();
            try {
                if (!shop()) {
                    m.add(Count.UNFINISHED, 1);
                }
            } finally {
                m.present.decrementAndGet();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            m.error(e.getClass().getSimpleName());
        }
    }

    /** False when the customer never got a final answer: a ticket, a sold-out message, or their own decision to leave. */
    private boolean shop() throws InterruptedException {
        LabMeter m = room.meter();
        Style style = style();
        boolean clicksTwice = chance(room.config().duplicatePercent());
        String admission = null;
        if (room.config().waitingRoom()) {
            Answer place = queue();
            if (place == null) {
                return false;
            }
            if ("SOLD_OUT".equals(place.text("state"))) {
                m.add(Count.SOLD_OUT, 1);
                return true;
            }
            admission = place.text("admissionToken");
        }

        String reservation = null;
        int wanted = 1 + ThreadLocalRandom.current().nextInt(2);
        int seats = 0;
        while (reservation == null) {
            if (room.over().getAsBoolean()) {
                return false;
            }
            Answer a = send("GET", "/api/events/" + room.eventId() + "/availability", null, false);
            if (!a.ok()) {
                pause(500);
                continue;
            }
            if (a.body().get("booked").size() == room.seats().size()) {
                m.add(Count.SOLD_OUT, 1);
                leaveQueue();
                return true;
            }
            List<Long> free = free(a.body());
            if (free.isEmpty()) {
                pause(500 + ThreadLocalRandom.current().nextLong(500)); // everything is held, and a hold may still be given up
                continue;
            }
            int at = ThreadLocalRandom.current().nextInt(free.size());
            List<Long> choice = free.subList(at, Math.min(free.size(), at + wanted));
            pause(100 + ThreadLocalRandom.current().nextLong(400)); // looking at the map while others do the same

            String key = UUID.randomUUID().toString();
            Map<String, Object> body = Map.of("eventId", room.eventId(), "seatIds", choice);
            boolean withoutRedis = room.redisFault().getAsBoolean();
            Answer held = send("POST", "/api/reservations", body, true, "Idempotency-Key", key, "X-Admission-Token", admission);
            if (held.status() == 409) {
                m.add(Count.SEAT_CONFLICTS, 1);
                continue;
            }
            if (held.status() == 403 && room.config().waitingRoom()) { // the shopping session ran out, so line up again
                Answer place = queue();
                if (place == null) {
                    return false;
                }
                if ("SOLD_OUT".equals(place.text("state"))) {
                    m.add(Count.SOLD_OUT, 1);
                    return true;
                }
                admission = place.text("admissionToken");
                continue;
            }
            if (!held.ok()) {
                pause(500);
                continue;
            }
            reservation = held.text("id");
            seats = choice.size();
            m.add(Count.HOLDS, 1);
            if (withoutRedis) {
                m.add(Count.HOLDS_DURING_REDIS_FAULT, 1);
            }
            if (clicksTwice) {
                again(send("POST", "/api/reservations", body, true, "Idempotency-Key", key, "X-Admission-Token", admission), reservation);
            }
        }

        if (style == Style.LEAVES) {
            send("DELETE", "/api/reservations/" + reservation, null, false);
            m.add(Count.ABANDONED, 1);
            leaveQueue();
            return true;
        }
        if (style == Style.DECLINED_FIRST) {
            String declined = startPayment(reservation, false);
            if (declined != null && send("POST", "/api/payments/" + declined + "/mock", Map.of("choice", "DECLINE"), false).ok()) {
                m.add(Count.DECLINED, 1);
            }
        }
        long began = System.nanoTime();
        String payment = startPayment(reservation, clicksTwice);
        if (payment == null) {
            return false;
        }
        String choice = style == Style.PAYS_LATE ? "DELAY" : "APPROVE";
        Answer paid = send("POST", "/api/payments/" + payment + "/mock", Map.of("choice", choice), false);
        if (clicksTwice) { // the provider also delivers its webhook a second time
            m.add(Count.DUPLICATES_SENT, 1);
            send("POST", "/api/payments/" + payment + "/mock", Map.of("choice", choice), false);
        }
        if (style == Style.PAYS_LATE) {
            m.add(Count.LATE_PAYMENTS, 1);
        }
        while (!"SUCCEEDED".equals(paid.text("status"))) {
            if (room.over().getAsBoolean() || (paid.ok() && !"PENDING".equals(paid.text("status")))) {
                return false;
            }
            pause(500);
            paid = send("GET", "/api/payments/" + payment, null, false);
        }
        m.purchase(System.nanoTime() - began);
        Answer mine = send("GET", "/api/bookings", null, false);
        if (mine.ok()) {
            if (mine.body().size() != 1) {
                m.add(Count.DUPLICATE_EFFECTS, 1);
            }
            m.add(Count.BUYERS, 1);
            m.add(Count.TICKETS, seats);
        }
        return mine.ok();
    }

    private String startPayment(String reservation, boolean twice) throws InterruptedException {
        String key = UUID.randomUUID().toString();
        for (int attempt = 0; attempt < 5; attempt++) {
            Answer started = send("POST", "/api/payments", Map.of("reservationId", reservation), false, "Idempotency-Key", key);
            if (started.ok()) {
                if (twice) {
                    again(send("POST", "/api/payments", Map.of("reservationId", reservation), false, "Idempotency-Key", key), started.text("id"));
                }
                return started.text("id");
            }
            pause(500);
        }
        return null;
    }

    private void again(Answer repeat, String expectedId) {
        room.meter().add(Count.DUPLICATES_SENT, 1);
        if (repeat.ok() && !expectedId.equals(repeat.text("id"))) {
            room.meter().add(Count.DUPLICATE_EFFECTS, 1);
        }
    }

    private Answer queue() throws InterruptedException {
        LabMeter m = room.meter();
        long began = System.nanoTime();
        String path = "/api/queue/" + room.eventId();
        m.inLine.incrementAndGet();
        try {
            Answer a = send("POST", path, null, false);
            while (!room.over().getAsBoolean()) {
                String state = a.ok() ? a.text("state") : "";
                if ("ADMITTED".equals(state) || "SOLD_OUT".equals(state)) {
                    m.queued(System.nanoTime() - began);
                    return a;
                }
                if ("NOT_JOINED".equals(state)) {
                    a = send("POST", path, null, false);
                    continue;
                }
                long wait = a.ok() && a.body().get("pollAfterMs") != null ? a.body().get("pollAfterMs").asLong() : 2_000;
                pause((long) (wait * (0.9 + ThreadLocalRandom.current().nextDouble() * 0.2)));
                a = send("GET", path, null, false);
            }
            return null;
        } finally {
            m.inLine.decrementAndGet();
        }
    }

    private void leaveQueue() throws InterruptedException {
        if (room.config().waitingRoom()) {
            send("DELETE", "/api/queue/" + room.eventId(), null, false);
        }
    }

    private List<Long> free(JsonNode availability) {
        Set<Long> taken = new HashSet<>();
        availability.get("held").forEach(n -> taken.add(n.asLong()));
        availability.get("booked").forEach(n -> taken.add(n.asLong()));
        List<Long> free = new ArrayList<>(room.seats());
        free.removeAll(taken);
        return free;
    }

    private Answer send(String method, String path, Object body, boolean hold, String... headers) throws InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(room.baseUrl() + path)).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(room.json().writeValueAsString(body)));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        for (int i = 0; i < headers.length; i += 2) {
            if (headers[i + 1] != null) {
                request.header(headers[i], headers[i + 1]);
            }
        }
        long began = System.nanoTime();
        try {
            HttpResponse<String> r = room.http().send(request.build(), HttpResponse.BodyHandlers.ofString());
            room.meter().request(System.nanoTime() - began, hold);
            // 409 and 403 are the normal answers to somebody who was too late. Anything else that failed is an error.
            if (r.statusCode() >= 400 && r.statusCode() != 409 && !(hold && r.statusCode() == 403)) {
                room.meter().error(method + " " + path.replaceAll("[0-9a-f-]{36}", "{id}") + " " + r.statusCode());
            }
            return new Answer(r.statusCode(), r.body().isEmpty() ? null : room.json().readTree(r.body()));
        } catch (IOException e) {
            room.meter().request(System.nanoTime() - began, hold);
            room.meter().error(method + " " + path.replaceAll("[0-9a-f-]{36}", "{id}") + " " + e.getClass().getSimpleName());
            return new Answer(0, null);
        }
    }

    private Style style() {
        int roll = ThreadLocalRandom.current().nextInt(100);
        LabConfig c = room.config();
        if (roll < c.declinePercent()) {
            return Style.DECLINED_FIRST;
        }
        if (roll < c.declinePercent() + c.latePaymentPercent()) {
            return Style.PAYS_LATE;
        }
        return roll < c.declinePercent() + c.latePaymentPercent() + c.abandonPercent() ? Style.LEAVES : Style.NORMAL;
    }

    private static boolean chance(int percent) {
        return ThreadLocalRandom.current().nextInt(100) < percent;
    }

    private static void pause(long millis) throws InterruptedException {
        Thread.sleep(Math.max(1, millis));
    }
}

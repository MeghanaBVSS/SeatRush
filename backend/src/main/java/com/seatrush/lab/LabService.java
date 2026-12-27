package com.seatrush.lab;

import com.seatrush.admin.AdminEventService;
import com.seatrush.common.ApiException;
import com.seatrush.common.AuditLog;
import com.seatrush.common.Faults;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import com.seatrush.events.Category;
import com.seatrush.events.EventStatus;
import com.seatrush.events.VenueLayout;
import com.seatrush.events.VenueLayout.Plan;
import com.seatrush.events.VenueService;
import com.seatrush.lab.LabMeter.Count;
import com.seatrush.lab.LabMeter.Latency;
import com.seatrush.waitingroom.WaitingRoomService;
import jakarta.annotation.PostConstruct;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one bounded on-sale at a time against this instance's own HTTP API, on a throwaway event with throwaway customers.
 * The database is only read to observe the result. When a run ends its event, bookings and accounts are deleted and
 * the measurements stay.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class LabService {
    record Limits(int maxUsers, int maxSeats, int maxSeconds) {}

    record Run(UUID id, String status, Instant startedAt, Instant finishedAt, String note, JsonNode config, JsonNode environment, JsonNode result) {}

    record Detail(Run run, List<JsonNode> samples) {}

    record Sample(long ms, String phase, int customers, int inLine, double requestsPerSecond, double p50, double p95, double p99, long requests,
                  long sold, long held, long available, long conflicts, long errors, long declined, long paymentsOpen, long outbox, long unhandled, boolean fault) {}

    private record Seats(long sold, long held, long available) {}

    private record Row(UUID id, String status, Instant startedAt, Instant finishedAt, String note, String config, String environment, String result) {}

    private record Stale(UUID id, UUID eventId) {}

    private static final int SAMPLE_MS = 500;
    private static final int SETTLE_SECONDS = 45;
    private static final String SELECT = "SELECT id, status, started_at, finished_at, note, config::text AS config, environment::text AS environment, result::text AS result FROM lab_runs";

    private final AdminEventService adminEvents;
    private final VenueService venues;
    private final WaitingRoomService waitingRoom;
    private final Faults faults;
    private final AuditLog audit;
    private final JwtEncoder jwt;
    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final JsonMapper json;
    private final SeatRushProperties props;
    private final Environment env;

    boolean enabled() {
        return props.lab() != null && props.lab().enabled();
    }

    @PostConstruct
    void refuseRealMoney() {
        if (enabled() && !"mock".equals(props.payments().provider())) {
            throw new IllegalStateException("LAB_ENABLED needs PAYMENT_PROVIDER=mock. The lab must never reach a real payment provider");
        }
    }

    Limits limits() {
        return new Limits(LabConfig.MAX_USERS, LabConfig.MAX_SEATS, LabConfig.MAX_SECONDS);
    }

    List<Run> runs() {
        return jdbc.sql(SELECT + " ORDER BY started_at DESC LIMIT 20").query(Row.class).list().stream().map(this::view).toList();
    }

    Detail run(UUID id, int after) {
        Row row = jdbc.sql(SELECT + " WHERE id = ?").param(id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Experiment"));
        return new Detail(view(row), jdbc.sql("SELECT data::text FROM lab_samples WHERE run_id = ? AND n > ? ORDER BY n").params(id, after)
                .query(String.class).list().stream().map(json::readTree).toList());
    }

    UUID start(UUID admin, LabConfig config) {
        if (!enabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "LAB_DISABLED", "The Engineering Lab is turned off in this environment");
        }
        config.check();
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO lab_runs (id, status, started_by, config, environment, started_at, heartbeat_at)
                    VALUES (?, 'RUNNING', ?, ?::jsonb, ?::jsonb, now(), now())""")
                    .params(id, admin, json.writeValueAsString(config), json.writeValueAsString(environment())).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("LAB_BUSY", "An experiment is already running");
        }
        audit.record(Instant.now(), "admin:" + admin, "LabRunStarted", id.toString(), Map.of("users", config.users(), "seats", config.seats(), "faults", config.faults()));
        Thread.ofPlatform().name("lab").daemon().start(() -> conduct(id, admin, config));
        return id;
    }

    void stop(UUID id) {
        if (jdbc.sql("UPDATE lab_runs SET stop_requested = true WHERE id = ? AND status = 'RUNNING'").param(id).update() == 0) {
            throw ApiException.conflict("LAB_NOT_RUNNING", "This experiment has already ended");
        }
    }

    private Map<String, Object> environment() {
        Runtime r = Runtime.getRuntime();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("processors", r.availableProcessors());
        m.put("heapMb", r.maxMemory() / 1024 / 1024);
        m.put("java", Runtime.version().feature());
        m.put("messaging", props.messaging().transport());
        m.put("databaseConnections", env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class, 0));
        return m;
    }

    // ---- one experiment ----

    private void conduct(UUID run, UUID admin, LabConfig config) {
        UUID event = null;
        try {
            event = prepare(run, admin, config);
            measure(run, event, config);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            finish(run, "BROKEN", null, "The server was shutting down");
        } catch (RuntimeException e) {
            log.error("Lab run {} broke", run, e);
            finish(run, "BROKEN", null, "The experiment could not be completed: " + e.getMessage());
        } finally {
            if (event != null) {
                faults.set(event, Set.of());
                sweep(run, event);
            }
        }
    }

    private UUID prepare(UUID run, UUID admin, LabConfig c) {
        String name = "Lab " + run.toString().substring(0, 8);
        UUID venue = venues.create(name, "Lab", "Lab", ZoneOffset.UTC, "LAB", layout(c.seats()));
        Instant starts = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        // Admissions are paced so that everybody would be let in within about 30 seconds if seats lasted that long.
        UUID event = tx.call(() -> {
            UUID id = adminEvents.create("admin:" + admin, new AdminEventService.CreateInput(venue, new AdminEventService.EventInput(name, "Lab", "Lab", Category.CONCERT,
                    starts, starts.minus(1, ChronoUnit.HOURS), 60, "All ages", "blue-stage", false, c.waitingRoom(), Math.max(300, c.users() * 2),
                    Math.max(20, c.seats()), 2), List.of(new AdminEventService.TierInput("Front", 6_000), new AdminEventService.TierInput("Rear", 4_000)))).getId();
            jdbc.sql("UPDATE events SET lab = true WHERE id = ?").param(id).update();
            return id;
        });
        adminEvents.changeStatus("admin:" + admin, event, EventStatus.ON_SALE);
        jdbc.sql("UPDATE lab_runs SET event_id = ? WHERE id = ?").params(event, run).update();
        // Accounts only. Reservations, payments and bookings can come from the API alone. "!" is not a valid hash, so nobody can sign in.
        jdbc.sql("""
                INSERT INTO users (id, email, password_hash, full_name, role, created_at)
                SELECT gen_random_uuid(), 'lab-' || :run || '-' || n || '@example.invalid', '!', 'Lab customer ' || n, 'CUSTOMER', now()
                FROM generate_series(1, :users) n""").param("run", run.toString()).param("users", c.users()).update();
        return event;
    }

    /** Two blocks at most, in rows of ten. */
    private static VenueLayout layout(int seats) {
        List<Plan> plans = new ArrayList<>();
        int rows = seats / 10;
        for (int left = rows, i = 0; left > 0; left -= 25, i++) {
            int n = Math.min(25, left);
            plans.add(new Plan(i == 0 ? "Front" : "Rear", VenueLayout.Shape.BLOCK, i + 1, n, 10, i == 0 ? 300 : 700, 160 + n * 9, 0, 200, 60, 120, false));
        }
        return VenueLayout.custom(plans);
    }

    private void measure(UUID run, UUID event, LabConfig c) throws InterruptedException {
        LabMeter meter = new LabMeter();
        AtomicBoolean over = new AtomicBoolean();
        AtomicBoolean faulty = new AtomicBoolean();
        List<Long> seats = jdbc.sql("SELECT id FROM event_seats WHERE event_id = ? ORDER BY id").param(event).query(Long.class).list();
        List<String> tokens = jdbc.sql("SELECT id FROM users WHERE email LIKE ?").param(emails(run)).query(UUID.class).list().stream().map(this::token).toList();
        String base = "http://localhost:" + env.getRequiredProperty("local.server.port");
        List<Sample> samples = new ArrayList<>();
        String outcome = null;
        Long outboxDrainedAt = null;
        long faultEndedAt = 0;
        long customersDoneAt = 0;

        ExecutorService customers = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("lab-customer-", 0).factory());
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).executor(Executors.newVirtualThreadPerTaskExecutor()).build();
        LabCustomer.Room room = new LabCustomer.Room(base, event, seats, c, http, json, meter,
                () -> faulty.get() && c.faults().contains(Faults.Kind.REDIS_DOWN), over::get);
        long began = System.nanoTime();
        try {
            tokens.forEach(t -> customers.submit(new LabCustomer(room, t)));
            customers.shutdown();
            long lastTick = began;
            long lastRequests = 0;
            for (int n = 0; ; n++) {
                Thread.sleep(Math.max(1, SAMPLE_MS * (n + 1L) - since(began)));
                long at = since(began);

                boolean wanted = !c.faults().isEmpty() && at >= c.faultAfterSeconds() * 1_000L && at < (c.faultAfterSeconds() + c.faultSeconds()) * 1_000L && !over.get();
                if (wanted != faulty.get()) {
                    faults.set(event, wanted ? c.faults() : Set.of());
                    faulty.set(wanted);
                    if (!wanted) {
                        faultEndedAt = at;
                    }
                }
                boolean done = customers.isTerminated();
                if (done && customersDoneAt == 0) {
                    customersDoneAt = at;
                }

                long now = System.nanoTime();
                long requests = meter.get(Count.REQUESTS);
                Sample s = sample(run, event, meter, at, done, faulty.get(), (requests - lastRequests) / ((now - lastTick) / 1e9));
                lastTick = now;
                lastRequests = requests;
                samples.add(s);
                jdbc.sql("INSERT INTO lab_samples (run_id, n, data) VALUES (?, ?, ?::jsonb)").params(run, n, json.writeValueAsString(s)).update();
                if (faultEndedAt > 0 && outboxDrainedAt == null && s.outbox() == 0) {
                    outboxDrainedAt = at;
                }

                if (jdbc.sql("UPDATE lab_runs SET heartbeat_at = now() WHERE id = ? RETURNING stop_requested").param(run).query(Boolean.class).single() && outcome == null) {
                    outcome = "STOPPED";
                    over.set(true);
                }
                if (at > LabConfig.MAX_SECONDS * 1_000L) {
                    over.set(true);
                }
                boolean faultPending = !c.faults().isEmpty() && !over.get() && at < (c.faultAfterSeconds() + c.faultSeconds()) * 1_000L;
                boolean settled = s.paymentsOpen() == 0 && s.outbox() == 0 && s.unhandled() == 0;
                if (done && !faultPending && (settled || at - customersDoneAt > SETTLE_SECONDS * 1_000L)) {
                    break;
                }
                if (at > (LabConfig.MAX_SECONDS + SETTLE_SECONDS + 30) * 1_000L) {
                    break;
                }
            }
        } finally {
            over.set(true);
            faults.set(event, Set.of());
            customers.shutdownNow();
            http.shutdownNow();
        }

        Map<String, Long> broken = invariants(event, meter);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("seconds", (customersDoneAt == 0 ? since(began) : customersDoneAt) / 1000.0);
        result.put("requests", meter.get(Count.REQUESTS));
        result.put("requestsPerSecond", Math.round(meter.get(Count.REQUESTS) * 1000.0 / Math.max(1, customersDoneAt)));
        result.put("peakRequestsPerSecond", Math.round(samples.stream().mapToDouble(Sample::requestsPerSecond).max().orElse(0)));
        meter.tick();
        Map<String, Latency> latency = new LinkedHashMap<>();
        latency.put("all", meter.overall());
        latency.put("hold", meter.holds());
        latency.put("purchase", meter.purchases());
        latency.put("queue", meter.queue());
        result.put("latency", latency);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Count k : Count.values()) {
            counts.put(k.name(), meter.get(k));
        }
        result.put("counts", counts);
        result.put("errors", meter.errors());
        result.put("invariants", broken);
        result.put("seats", seats(event));
        result.put("faultApplied", faultEndedAt > 0);
        result.put("peakOutbox", samples.stream().mapToLong(Sample::outbox).max().orElse(0));
        if (faultEndedAt > 0 && outboxDrainedAt != null && c.faults().contains(Faults.Kind.BROKER_DOWN)) {
            result.put("outboxRecoveryMs", outboxDrainedAt - faultEndedAt);
        }
        boolean intact = broken.values().stream().allMatch(v -> v == 0);
        finish(run, !intact ? "FAILED" : outcome != null ? outcome : "PASSED", result, null);
    }

    private Sample sample(UUID run, UUID event, LabMeter m, long at, boolean done, boolean fault, double rate) {
        Latency l = m.tick();
        Seats s = seats(event);
        long open = jdbc.sql("SELECT count(*) FROM payments p JOIN reservations r ON r.id = p.reservation_id WHERE r.event_id = ? AND r.status = 'ACTIVE' AND p.status = 'PENDING'")
                .param(event).query(Long.class).single();
        long outbox = jdbc.sql("SELECT count(*) FROM outbox_events WHERE published_at IS NULL AND payload->'data'->>'eventId' = ?").param(event.toString()).query(Long.class).single();
        // Published is not yet handled: the consumers may still be working through the last messages.
        long unhandled = done ? unhandled(event) : 0;
        return new Sample(at, done ? "SETTLING" : "SELLING", m.present.get(), m.inLine.get(), Math.round(rate * 10) / 10.0, l.p50(), l.p95(), l.p99(), m.get(Count.REQUESTS),
                s.sold(), s.held(), s.available(), m.get(Count.SEAT_CONFLICTS), m.get(Count.ERRORS), m.get(Count.DECLINED), open, outbox, unhandled, fault);
    }

    /** Messages about this event that a consumer has not finished with. */
    private long unhandled(UUID event) {
        return jdbc.sql("""
                SELECT count(*) FROM outbox_events o CROSS JOIN (VALUES ('notifications'), ('audit')) c (name)
                WHERE o.payload->'data'->>'eventId' = :event AND o.created_at > now() - interval '1 hour'
                  AND NOT EXISTS (SELECT 1 FROM processed_messages p WHERE p.consumer = c.name AND p.message_id = o.id)
                  AND NOT EXISTS (SELECT 1 FROM dead_letters d WHERE d.payload LIKE '%' || o.id || '%')""").param("event", event.toString()).query(Long.class).single();
    }

    private Seats seats(UUID event) {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'BOOKED') AS sold, count(*) FILTER (WHERE status = 'HELD') AS held,
                       count(*) FILTER (WHERE status = 'AVAILABLE') AS available FROM event_seats WHERE event_id = ?""").param(event).query(Seats.class).single();
    }

    /** Counted in PostgreSQL after the run. Every value must be zero, whatever was broken on purpose. */
    private Map<String, Long> invariants(UUID event, LabMeter meter) {
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("seatsSoldTwice", count("(SELECT 1 FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id WHERE b.event_id = ? AND bs.active GROUP BY bs.event_seat_id HAVING count(*) > 1) x", event));
        m.put("seatsWithoutBooking", count("event_seats es WHERE es.event_id = ? AND (es.status = 'BOOKED') <> EXISTS (SELECT 1 FROM booking_seats bs WHERE bs.event_seat_id = es.id AND bs.active)", event));
        m.put("bookingsWithoutPayment", count("bookings b WHERE b.event_id = ? AND (SELECT count(*) FROM payments p WHERE p.reservation_id = b.reservation_id AND p.status = 'SUCCEEDED') <> 1", event));
        m.put("customersChargedTwice", count("(SELECT 1 FROM mock_provider_charges c JOIN payments p ON p.id = c.payment_id JOIN reservations r ON r.id = p.reservation_id WHERE r.event_id = ? AND c.status = 'SUCCEEDED' AND c.refund_ref IS NULL GROUP BY r.id HAVING count(*) > 1) x", event));
        m.put("seatsStuckOnHold", count("event_seats es JOIN reservations r ON r.id = es.reservation_id WHERE es.event_id = ? AND es.status = 'HELD' AND r.status <> 'ACTIVE'", event));
        m.put("customersNotToldOnce", count("bookings b WHERE b.event_id = ? AND (SELECT count(*) FROM notifications n WHERE n.user_id = b.user_id AND n.link = '/account/bookings/' || b.id) <> 1", event));
        m.put("duplicateEffects", meter.get(Count.DUPLICATE_EFFECTS));
        return m;
    }

    private long count(String from, UUID event) {
        return jdbc.sql("SELECT count(*) FROM " + from).param(event).query(Long.class).single();
    }

    private void finish(UUID run, String status, Map<String, Object> result, String note) {
        jdbc.sql("UPDATE lab_runs SET status = ?, result = ?::jsonb, note = ?, finished_at = now() WHERE id = ? AND status = 'RUNNING'")
                .params(status, result == null ? null : json.writeValueAsString(result), note, run).update();
    }

    // ---- cleaning up ----

    /** An instance that died in the middle of a run cannot clean up, so another one does. */
    @Scheduled(fixedDelay = 30_000, initialDelay = 10_000)
    void adoptOrphans() {
        if (!enabled()) {
            return;
        }
        jdbc.sql("""
                UPDATE lab_runs SET status = 'BROKEN', note = 'The instance that ran this experiment stopped', finished_at = now()
                WHERE status = 'RUNNING' AND heartbeat_at < now() - interval '60 seconds'""").update();
        jdbc.sql("SELECT r.id, r.event_id FROM lab_runs r JOIN events e ON e.id = r.event_id WHERE r.status <> 'RUNNING' AND r.finished_at < now() - interval '30 seconds'")
                .query(Stale.class).list().forEach(s -> sweep(s.id(), s.eventId()));
    }

    private void sweep(UUID run, UUID event) {
        // Deleting a customer whose messages are still on their way would turn those messages into dead letters.
        boolean waitLonger = jdbc.sql("SELECT finished_at > now() - interval '10 minutes' FROM lab_runs WHERE id = ?").param(run).query(Boolean.class).single();
        if (waitLonger && unhandled(event) > 0) {
            return; // adoptOrphans comes back for it
        }
        try {
            tx.run(() -> {
                String users = "(SELECT id FROM users WHERE email LIKE '" + emails(run) + "')";
                String reservations = "(SELECT id FROM reservations WHERE event_id = :e)";
                String payments = "(SELECT id FROM payments WHERE reservation_id IN " + reservations + ")";
                UUID venue = jdbc.sql("SELECT venue_id FROM events WHERE id = ? AND lab FOR UPDATE").param(event).query(UUID.class).optional().orElse(null);
                if (venue == null) {
                    return; // already gone, or not a lab event: nothing here may touch a real one
                }
                for (String sql : List.of(
                        "DELETE FROM booking_seats WHERE booking_id IN (SELECT id FROM bookings WHERE event_id = :e)",
                        "DELETE FROM reservation_seats WHERE reservation_id IN " + reservations,
                        "DELETE FROM refunds WHERE payment_id IN " + payments,
                        "DELETE FROM payment_events WHERE payment_id IN " + payments,
                        "DELETE FROM mock_provider_charges WHERE payment_id IN " + payments,
                        "DELETE FROM payments WHERE reservation_id IN " + reservations,
                        "DELETE FROM event_seats WHERE event_id = :e",
                        "DELETE FROM bookings WHERE event_id = :e",
                        "DELETE FROM reservations WHERE event_id = :e",
                        "DELETE FROM price_tiers WHERE event_id = :e",
                        "DELETE FROM processed_messages WHERE message_id IN (SELECT id FROM outbox_events WHERE payload->'data'->>'eventId' = :text)",
                        "DELETE FROM outbox_events WHERE payload->'data'->>'eventId' = :text",
                        "DELETE FROM audit_log WHERE details->>'eventId' = :text",
                        "DELETE FROM events WHERE id = :e",
                        "DELETE FROM venue_seats WHERE section_id IN (SELECT id FROM venue_sections WHERE venue_id = :venue)",
                        "DELETE FROM venue_sections WHERE venue_id = :venue",
                        "DELETE FROM venues WHERE id = :venue",
                        "DELETE FROM notifications WHERE user_id IN " + users,
                        "DELETE FROM users WHERE id IN " + users)) {
                    jdbc.sql(sql).param("e", event).param("text", event.toString()).param("venue", venue).update();
                }
            });
            waitingRoom.forget(event);
        } catch (DataAccessException e) {
            log.warn("Lab event {} not cleaned up yet, will try again: {}", event, e.getMessage());
        }
    }

    private static String emails(UUID run) {
        return "lab-" + run + "-%@example.invalid";
    }

    private String token(UUID user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(user.toString()).issuedAt(now).expiresAt(now.plus(5, ChronoUnit.MINUTES))
                .claim("role", "CUSTOMER").claim("typ", "access").build();
        return jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private Run view(Row r) {
        return new Run(r.id(), r.status(), r.startedAt(), r.finishedAt(), r.note(), json.readTree(r.config()), json.readTree(r.environment()),
                r.result() == null ? null : json.readTree(r.result()));
    }

    private static long since(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000;
    }
}

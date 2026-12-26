package com.seatrush;

import com.seatrush.admin.AdminEventService;
import com.seatrush.admin.AdminEventService.TierInput;
import com.seatrush.auth.AuthService;
import com.seatrush.auth.User;
import com.seatrush.auth.UserRepository;
import com.seatrush.common.TxRunner;
import com.seatrush.events.Category;
import com.seatrush.events.Event;
import com.seatrush.events.EventRepository;
import com.seatrush.events.EventStatus;
import com.seatrush.events.VenueLayout;
import com.seatrush.events.VenueService;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the whole application against real PostgreSQL, Redis and Kafka containers, over real HTTP.
 * Containers and the Spring context are shared by all subclasses; each test creates its own event and users.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "spring.datasource.hikari.maximum-pool-size=16"})
public abstract class IntegrationTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1").withEnv("KAFKA_HEAP_OPTS", "-Xmx384m");

    static {
        org.testcontainers.lifecycle.Startables.deepStart(POSTGRES, REDIS, KAFKA).join();
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("seatrush.auth.jwt-secret", () -> "test-only-jwt-secret-".repeat(3));
        r.add("seatrush.auth.registrations-per-hour", () -> 10_000);
        r.add("seatrush.waiting-room.token-secret", () -> "test-only-admission-secret-".repeat(2));
        r.add("seatrush.waiting-room.disconnect-after", () -> "4s");
        r.add("seatrush.bookings.ticket-secret", () -> "test-only-ticket-secret-".repeat(2));
        r.add("seatrush.payments.mock-webhook-secret", () -> MOCK_SECRET);
        r.add("seatrush.payments.mock-delay", () -> "1s");
    }

    protected static final String MOCK_SECRET = "test-only-mock-webhook-secret-0123456789";

    protected record Reply(int status, JsonNode body, HttpHeaders headers) {
        public String code() {
            return body == null || body.get("code") == null ? null : body.get("code").asString();
        }

        public String text(String field) {
            return body.get(field).asString();
        }
    }

    protected record Customer(UUID id, String email, String token) {}

    @LocalServerPort
    protected int port;
    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected JsonMapper json;
    @Autowired
    protected StringRedisTemplate redis;
    @Autowired
    protected TxRunner tx;
    @Autowired
    protected EventRepository events;
    @Autowired
    protected AdminEventService admin;
    @Autowired
    private VenueService venues;
    @Autowired
    private UserRepository users;
    @Autowired
    private JwtEncoder jwt;
    private RestClient http;

    // ---- HTTP ----

    protected Reply call(HttpMethod method, String path, Customer as, Object body, String... headers) {
        if (http == null) {
            http = RestClient.builder().baseUrl("http://localhost:" + port).requestFactory(new JdkClientHttpRequestFactory())
                    .defaultStatusHandler(s -> true, (q, s) -> { }).build();
        }
        RestClient.RequestBodySpec spec = http.method(method).uri(path);
        if (as != null) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + as.token());
        }
        for (int i = 0; i < headers.length; i += 2) {
            spec.header(headers[i], headers[i + 1]);
        }
        if (body != null) {
            spec.contentType(MediaType.APPLICATION_JSON).body(body instanceof String s ? s : json.writeValueAsString(body));
        }
        ResponseEntity<String> r = spec.retrieve().toEntity(String.class);
        String text = r.getBody();
        return new Reply(r.getStatusCode().value(), text == null || text.isBlank() ? null : json.readTree(text), r.getHeaders());
    }

    protected Reply get(String path, Customer as) {
        return call(HttpMethod.GET, path, as, null);
    }

    protected Reply post(String path, Customer as, Object body, String... headers) {
        return call(HttpMethod.POST, path, as, body, headers);
    }

    protected Reply reserve(Customer c, UUID event, List<Long> seats, String key, String... headers) {
        List<String> h = new ArrayList<>(List.of("Idempotency-Key", key));
        h.addAll(List.of(headers));
        return post("/api/reservations", c, Map.of("eventId", event, "seatIds", seats), h.toArray(String[]::new));
    }

    protected Reply startPayment(Customer c, String reservationId) {
        return post("/api/payments", c, Map.of("reservationId", reservationId), "Idempotency-Key", key());
    }

    protected Reply pay(Customer c, String paymentId, String choice) {
        return post("/api/payments/" + paymentId + "/mock", c, Map.of("choice", choice));
    }

    /** Reserve, pay and return the booking id. */
    protected String book(Customer c, UUID event, List<Long> seats) {
        String reservation = reserve(c, event, seats, key()).text("id");
        String payment = startPayment(c, reservation).text("id");
        return pay(c, payment, "APPROVE").text("bookingId");
    }

    // ---- fixtures ----

    protected static String key() {
        return UUID.randomUUID().toString();
    }

    /** A user row plus an access token signed with the application's own encoder; login itself is covered by AuthIT. */
    protected Customer customer() {
        return account(User.Role.CUSTOMER);
    }

    protected Customer administrator() {
        return account(User.Role.ADMIN);
    }

    private Customer account(User.Role role) {
        UUID id = UUID.randomUUID();
        String email = id + "@example.test";
        users.save(new User(id, email, "{unusable}", "Test Person", role, Instant.now()));
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(id.toString()).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600)).claim("role", role.name()).claim("typ", "access").build();
        return new Customer(id, email, jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue());
    }

    /** An on-sale event with exactly 100 seats. */
    protected Event event() {
        return event(false, 6_000, 1_000);
    }

    protected Event event(boolean waitingRoom, int ratePerMinute, int maxActive) {
        UUID venue = venues.create("Venue " + key(), "Testville", "1 Test Street", java.time.ZoneOffset.UTC, VenueLayout.Kind.CLUB);
        Instant start = Instant.now().plus(30, ChronoUnit.DAYS);
        Event e = events.save(Event.builder().id(UUID.randomUUID()).slug("event-" + key()).title("Test Event").tagline("t").description("d")
                .category(Category.CONCERT).venueId(venue).startsAt(start).doorsAt(start).durationMinutes(60).ageLimit("All ages")
                .imageKey("circus").status(EventStatus.ON_SALE).waitingRoom(waitingRoom).admissionRatePerMin(ratePerMinute)
                .maxActiveSessions(maxActive).maxSeatsPerOrder(6).createdAt(Instant.now()).updatedAt(Instant.now()).build());
        tx.run(() -> admin.createInventory(e.getId(), venue, List.of(new TierInput("Front", 5_000), new TierInput("Rear", 3_000))));
        return e;
    }

    protected List<Long> seats(UUID event) {
        return jdbc.sql("SELECT id FROM event_seats WHERE event_id = ? ORDER BY id").param(event).query(Long.class).list();
    }

    protected String seatStatus(long seat) {
        return jdbc.sql("SELECT status FROM event_seats WHERE id = ?").param(seat).query(String.class).single();
    }

    protected int count(String sql, Object... params) {
        return jdbc.sql("SELECT count(*) " + sql).params(params).query(Integer.class).single();
    }

    /** Moves a hold into the past, as if its time had run out. */
    protected void lapse(String reservationId) {
        jdbc.sql("UPDATE reservations SET created_at = now() - interval '10 minutes', expires_at = now() - interval '1 second' WHERE id = ?::uuid")
                .param(reservationId).update();
    }

    protected static void eventually(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting until " + what);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Releases all tasks at the same instant and returns their results. */
    protected static <T> List<T> together(List<Callable<T>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> futures = tasks.stream().map(t -> pool.submit(() -> {
                start.await();
                return t.call();
            })).toList();
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        }
    }

    /** Invariants that must hold after every scenario. */
    protected void assertBooksBalance(UUID event) {
        org.assertj.core.api.SoftAssertions.assertSoftly(s -> {
            s.assertThat(count("FROM (SELECT event_seat_id FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id WHERE b.event_id = ? AND bs.active GROUP BY 1 HAVING count(*) > 1) x", event))
                    .as("seats sold twice").isZero();
            s.assertThat(count("FROM event_seats es WHERE es.event_id = ? AND (es.status = 'BOOKED') <> EXISTS (SELECT 1 FROM booking_seats bs WHERE bs.event_seat_id = es.id AND bs.active)", event))
                    .as("seat state differs from bookings").isZero();
            s.assertThat(count("FROM event_seats es JOIN reservations r ON r.id = es.reservation_id WHERE es.event_id = ? AND es.status = 'HELD' AND r.status <> 'ACTIVE'", event))
                    .as("seats held by closed reservations").isZero();
            s.assertThat(count("FROM bookings b WHERE b.event_id = ? AND b.status = 'CONFIRMED' AND (SELECT count(*) FROM payments p WHERE p.reservation_id = b.reservation_id AND p.status = 'SUCCEEDED') <> 1", event))
                    .as("bookings without exactly one payment").isZero();
            s.assertThat(count("FROM mock_provider_charges c JOIN payments p ON p.id = c.payment_id JOIN reservations r ON r.id = p.reservation_id WHERE r.event_id = ? AND c.status = 'SUCCEEDED' AND c.refund_ref IS NULL AND p.status NOT IN ('SUCCEEDED', 'PENDING', 'REFUND_PENDING')", event))
                    .as("money kept without a booking").isZero();
        });
    }
}

package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.seatrush.events.Event;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Who may call what. The endpoint list comes from the running application, so a new endpoint is checked without anyone remembering to. */
class SecurityIT extends IntegrationTest {
    /** Everything a visitor may reach without signing in. Adding to this list should be a deliberate act. */
    private static final Set<String> PUBLIC = Set.of(
            "POST /api/auth/register", "POST /api/auth/login", "POST /api/auth/refresh", "POST /api/auth/logout",
            "GET /api/events", "GET /api/events/cities", "GET /api/events/{idOrSlug}", "GET /api/events/{eventId}/seat-map",
            "GET /api/events/{eventId}/seat-options", "GET /api/events/{eventId}/availability",
            "GET /api/payments/config", "POST /api/tickets/check", "POST /api/webhooks/{provider}");
    private static final String SECRET = "test-only-jwt-secret-".repeat(3);

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private Set<String> endpoints() {
        Set<String> all = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, method) -> {
            if (method.getBeanType().getPackageName().startsWith("com.seatrush")) {
                info.getMethodsCondition().getMethods().forEach(m ->
                        info.getPatternValues().forEach(path -> all.add(m.name() + " " + path)));
            }
        });
        return all;
    }

    private Reply send(String endpoint, Customer as) {
        String[] parts = endpoint.split(" ");
        HttpMethod method = HttpMethod.valueOf(parts[0]);
        String path = parts[1].replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
        return call(method, path, as, method == HttpMethod.GET || method == HttpMethod.DELETE ? null : "{}");
    }

    @Test
    void everyEndpointThatIsNotListedAsPublicNeedsASignIn() {
        Set<String> all = endpoints();
        assertThat(all).hasSizeGreaterThan(60).containsAll(PUBLIC);
        List<String> open = all.stream().filter(e -> !PUBLIC.contains(e)).filter(e -> send(e, null).status() != 401).toList();
        assertThat(open).isEmpty();
    }

    @Test
    void customersCannotReachAnyAdministratorEndpoint() {
        Customer customer = customer();
        List<String> admin = endpoints().stream().filter(e -> e.contains(" /api/admin")).toList();
        assertThat(admin).hasSizeGreaterThan(25);
        assertThat(admin.stream().filter(e -> send(e, customer).status() != 403).toList()).isEmpty();
    }

    @Test
    void anotherCustomersPurchaseLooksAsIfItDidNotExist() {
        Event e = event();
        Customer owner = customer();
        Customer stranger = customer();
        String reservation = reserve(owner, e.getId(), seats(e.getId()).subList(0, 1), key()).text("id");
        String payment = startPayment(owner, reservation).text("id");
        assertThat(get("/api/reservations/" + reservation, stranger).status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, "/api/reservations/" + reservation, stranger, null).status()).isEqualTo(404);
        assertThat(startPayment(stranger, reservation).status()).isEqualTo(404);
        assertThat(get("/api/payments/" + payment, stranger).status()).isEqualTo(404);
        assertThat(pay(stranger, payment, "APPROVE").status()).isEqualTo(404);

        String booking = pay(owner, payment, "APPROVE").text("bookingId");
        String ticket = get("/api/bookings/" + booking, owner).body().get("tickets").get(0).get("id").asString();
        assertThat(get("/api/bookings/" + booking, stranger).status()).isEqualTo(404);
        assertThat(get("/api/bookings/" + booking + "/pdf", stranger).status()).isEqualTo(404);
        assertThat(post("/api/bookings/" + booking + "/cancel", stranger, null).status()).isEqualTo(404);
        assertThat(get("/api/tickets/" + ticket, stranger).status()).isEqualTo(404);
        assertThat(get("/api/tickets/" + ticket + "/pdf", stranger).status()).isEqualTo(404);
        assertThat(post("/api/tickets/" + ticket + "/transfer", stranger, Map.of("email", "x@example.test")).status()).isEqualTo(404);
        assertThat(get("/api/bookings/" + booking, owner).body().get("booking").get("status").asString()).isEqualTo("CONFIRMED");
    }

    @Test
    void forgedTokensAreRefused() throws Exception {
        Customer c = customer();
        Instant now = Instant.now();
        JWTClaimsSet good = new JWTClaimsSet.Builder().subject(c.id().toString()).issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600))).claim("role", "ADMIN").claim("typ", "access").build();
        assertThat(as(c, signed(good, JWSAlgorithm.HS256, SECRET))).as("the control: a properly signed token works").isEqualTo(200);

        assertThat(as(c, new PlainJWT(good).serialize())).as("no signature").isEqualTo(401);
        assertThat(as(c, signed(good, JWSAlgorithm.HS256, "another-secret-".repeat(5)))).as("wrong key").isEqualTo(401);
        assertThat(as(c, signed(good, JWSAlgorithm.HS384, SECRET))).as("wrong algorithm").isEqualTo(401);
        assertThat(as(c, signed(new JWTClaimsSet.Builder(good).expirationTime(Date.from(now.minusSeconds(120))).build(), JWSAlgorithm.HS256, SECRET)))
                .as("expired").isEqualTo(401);
        assertThat(as(c, signed(new JWTClaimsSet.Builder(good).claim("typ", "admission").build(), JWSAlgorithm.HS256, SECRET)))
                .as("a token made for something else").isEqualTo(401);
        String[] own = c.token().split("\\.");
        String[] admin = signed(good, JWSAlgorithm.HS256, "another-secret-".repeat(5)).split("\\.");
        assertThat(as(c, own[0] + "." + admin[1] + "." + own[2])).as("claims swapped under a valid signature").isEqualTo(401);
    }

    private int as(Customer c, String token) {
        return get("/api/admin/overview", new Customer(c.id(), c.email(), token)).status();
    }

    private static String signed(JWTClaimsSet claims, JWSAlgorithm algorithm, String secret) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(algorithm), claims);
        jwt.sign(new MACSigner(secret.getBytes()));
        return jwt.serialize();
    }

    @Test
    void oneAccountCannotFloodTheServerWithChanges() throws Exception {
        Customer noisy = customer();
        List<java.util.concurrent.Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 260; i++) {
            calls.add(() -> post("/api/notifications/read", noisy, null).status());
        }
        List<Integer> answers = together(calls);
        assertThat(answers).filteredOn(s -> s == 429).hasSizeBetween(1, 20);
        assertThat(get("/api/notifications", noisy).status()).as("reading still works").isEqualTo(200);
        assertThat(post("/api/notifications/read", customer(), null).status()).as("others are unaffected").isLessThan(400);
    }
}

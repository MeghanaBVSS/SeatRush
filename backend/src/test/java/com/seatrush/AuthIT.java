package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

class AuthIT extends IntegrationTest {
    private static final String PASSWORD = "correct horse battery";

    @Test
    void registerLoginRefreshLogout() {
        String email = "New." + UUID.randomUUID() + "@Example.test";
        Reply registered = post("/api/auth/register", null, Map.of("email", email, "password", PASSWORD, "fullName", "New Person"));
        assertThat(registered.status()).isEqualTo(201);
        assertThat(registered.body().at("/user/role").asString()).isEqualTo("CUSTOMER");
        assertThat(jdbc.sql("SELECT password_hash FROM users WHERE email = ?").param(email.toLowerCase()).query(String.class).single())
                .startsWith("$2a$12$");
        assertThat(post("/api/auth/register", null, Map.of("email", email.toUpperCase(), "password", PASSWORD, "fullName", "X")).code())
                .isEqualTo("EMAIL_TAKEN");

        Reply login = post("/api/auth/login", null, Map.of("email", email, "password", PASSWORD));
        assertThat(login.status()).isEqualTo(200);
        String setCookie = login.headers().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/auth");
        Customer me = new Customer(null, email, login.text("accessToken"));
        assertThat(get("/api/auth/me", me).text("email")).isEqualTo(email.toLowerCase());

        String cookie = cookie(login);
        assertThat(post("/api/auth/refresh", null, null, "Cookie", cookie).code()).as("no marker header").isEqualTo("CSRF");
        Reply refreshed = refresh(cookie);
        assertThat(refreshed.status()).isEqualTo(200);
        assertThat(cookie(refreshed)).isNotEqualTo(cookie);

        // the old token was rotated away: using it again looks like theft and ends the whole session
        // A reload can lose the rotated cookie, so the old one works for a few seconds. Later it means theft.
        Reply retried = refresh(cookie);
        assertThat(retried.status()).isEqualTo(200);
        jdbc.sql("UPDATE refresh_tokens SET revoked_at = revoked_at - interval '11 seconds' WHERE revoked_at IS NOT NULL").update();
        assertThat(refresh(cookie).code()).isEqualTo("SESSION_EXPIRED");
        assertThat(refresh(cookie(refreshed)).code()).isEqualTo("SESSION_EXPIRED");
        assertThat(refresh(cookie(retried)).code()).isEqualTo("SESSION_EXPIRED");

        String second = cookie(post("/api/auth/login", null, Map.of("email", email, "password", PASSWORD)));
        assertThat(post("/api/auth/logout", null, null, "Cookie", second, "X-Requested-With", "seatrush").status()).isEqualTo(204);
        assertThat(refresh(second).status()).isEqualTo(401);
    }

    @Test
    void repeatedWrongPasswordsLockTheAccountForThatAddress() {
        String email = UUID.randomUUID() + "@example.test";
        post("/api/auth/register", null, Map.of("email", email, "password", PASSWORD, "fullName", "P"));
        for (int i = 0; i < 5; i++) {
            assertThat(post("/api/auth/login", null, Map.of("email", email, "password", "wrong-password")).code()).isEqualTo("BAD_CREDENTIALS");
        }
        assertThat(post("/api/auth/login", null, Map.of("email", email, "password", PASSWORD)).status()).isEqualTo(429);
    }

    @Test
    void weakInputIsRejectedWithoutEchoingIt() {
        Reply r = post("/api/auth/register", null, Map.of("email", "nope", "password", "short", "fullName", " "));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION");
        assertThat(r.body().toString()).doesNotContain("short");
    }

    @Test
    void protectedEndpointsNeedASessionAndAdminNeedsTheRole() {
        Customer c = customer();
        for (String path : List.of("/api/bookings", "/api/notifications", "/api/auth/me", "/api/admin/overview")) {
            assertThat(get(path, null).status()).as(path).isEqualTo(401);
        }
        for (String path : List.of("/api/admin/overview", "/api/admin/audit", "/api/admin/events", "/api/admin/venues")) {
            assertThat(get(path, c).status()).as(path).isEqualTo(403);
        }
        assertThat(post("/api/admin/venues", c, Map.of()).status()).isEqualTo(403);
        assertThat(get("/api/admin/overview", administrator()).status()).isEqualTo(200);
    }

    @Test
    void tamperedAndForeignTokensAreRejected() {
        Customer c = customer();
        String[] parts = c.token().split("\\.");
        String elevated = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                new String(java.util.Base64.getUrlDecoder().decode(parts[1])).replace("CUSTOMER", "ADMIN").getBytes());
        assertThat(get("/api/admin/overview", new Customer(null, null, parts[0] + "." + elevated + "." + parts[2])).status()).isEqualTo(401);
        String none = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes());
        assertThat(get("/api/admin/overview", new Customer(null, null, none + "." + elevated + ".")).status()).isEqualTo(401);
    }

    @Test
    void searchTreatsHostileInputAsText() {
        Event e = event();
        for (String q : List.of("' OR 1=1 --", "%", "\\", "'; DROP TABLE users; --")) {
            Reply r = call(HttpMethod.GET, "/api/events?q=" + java.net.URLEncoder.encode(q, java.nio.charset.StandardCharsets.UTF_8).replace("+", " "), null, null);
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.body().get("total").asInt()).as(q).isZero();
        }
        assertThat(get("/api/events?sort=price-asc;drop", null).status()).isEqualTo(200);
        assertThat(get("/api/events/" + e.getSlug(), null).status()).isEqualTo(200);
        assertThat(count("FROM users")).isPositive();
    }

    private Reply refresh(String cookie) {
        return post("/api/auth/refresh", null, null, "Cookie", cookie, "X-Requested-With", "seatrush");
    }

    private static String cookie(Reply r) {
        return r.headers().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
    }
}

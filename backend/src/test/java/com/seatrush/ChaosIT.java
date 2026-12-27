package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.seatrush.common.Breakers;
import com.seatrush.events.Event;
import com.seatrush.inventory.HoldReconciler;
import com.zaxxer.hikari.HikariDataSource;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/** Real network faults: the application reaches PostgreSQL and Redis through Toxiproxy, and the Kafka broker is frozen. */
class ChaosIT extends IntegrationTest {
    private static final ToxiproxyContainer TOXIPROXY = new ToxiproxyContainer("shopify/toxiproxy:2.1.4");
    private static final Proxy database;
    private static final Proxy cache;

    static {
        TOXIPROXY.start();
        ToxiproxyClient client = new ToxiproxyClient(TOXIPROXY.getHost(), TOXIPROXY.getControlPort());
        try {
            database = client.createProxy("postgres", "0.0.0.0:8666", address(POSTGRES) + ":5432");
            cache = client.createProxy("redis", "0.0.0.0:8667", address(REDIS) + ":6379");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String address(org.testcontainers.containers.GenericContainer<?> container) {
        return container.getContainerInfo().getNetworkSettings().getNetworks().values().iterator().next().getIpAddress();
    }

    /** These win over the direct addresses that the base class registers. */
    @DynamicPropertySource
    static void throughTheProxy(DynamicPropertyRegistry r) {
        r.add("spring.datasource.hikari.jdbc-url", () -> "jdbc:postgresql://" + TOXIPROXY.getHost() + ":" + TOXIPROXY.getMappedPort(8666) + "/" + POSTGRES.getDatabaseName()
                + "?connectTimeout=2&socketTimeout=5");
        r.add("spring.data.redis.url", () -> "redis://" + TOXIPROXY.getHost() + ":" + TOXIPROXY.getMappedPort(8667));
        r.add("spring.data.redis.timeout", () -> "500ms");
        r.add("spring.datasource.hikari.connection-timeout", () -> 2000);
    }

    @Autowired
    Breakers breakers;
    @Autowired
    HoldReconciler reconciler;
    @Autowired
    HikariDataSource pool;

    /** Without this, a wrong address would let every test below pass without any fault. */
    @Test
    void trafficReallyGoesThroughTheProxy() throws IOException {
        cache.disable();
        assertThatThrownBy(() -> redis.opsForValue().get("x")).isInstanceOf(DataAccessException.class);
        database.disable();
        assertThat(get("/api/events", null).status()).isEqualTo(503);
    }

    @AfterEach
    void repair() throws IOException {
        for (Proxy p : List.of(database, cache)) {
            p.enable();
            for (var toxic : p.toxics().getAll()) {
                toxic.remove();
            }
        }
        // Connections that were cut stay in the pool until something uses them, which must not be the next test.
        pool.getHikariPoolMXBean().softEvictConnections();
        eventually("PostgreSQL answers again", () -> {
            try {
                return count("FROM venues") >= 0;
            } catch (DataAccessException e) {
                return false;
            }
        });
        eventually("Redis is trusted again", () -> {
            get("/api/events", null);
            redisProbe();
            return breakers.of(Breakers.REDIS).getState().name().equals("CLOSED");
        });
    }

    private void redisProbe() {
        try {
            breakers.redis(() -> redis.opsForValue().get("probe"));
        } catch (RuntimeException e) {
            // still recovering
        }
    }

    private List<Integer> rush(Event e, int customers, int seatCount) throws Exception {
        List<Long> seats = seats(e.getId()).subList(0, seatCount);
        List<Callable<Integer>> attempts = new ArrayList<>();
        for (int i = 0; i < customers; i++) {
            Customer c = customer();
            long seat = seats.get(i % seatCount);
            attempts.add(() -> reserve(c, e.getId(), List.of(seat), key()).status());
        }
        return together(attempts);
    }

    @Test
    void salesContinueWithoutRedisAndNobodyGetsTheSameSeat() throws Exception {
        Event e = event();
        Customer buyer = customer();
        cache.disable();

        assertThat(rush(e, 60, 10)).filteredOn(s -> s == 201).hasSize(10);
        assertThat(book(buyer, e.getId(), seats(e.getId()).subList(20, 22))).isNotNull();
        assertBooksBalance(e.getId());

        cache.enable();
        eventually("claims are rebuilt from PostgreSQL", () -> {
            try {
                reconciler.reconcile(Duration.ZERO);
                return Boolean.TRUE.equals(redis.hasKey("hold:{" + e.getId() + "}:" + seats(e.getId()).getFirst()));
            } catch (RuntimeException ex) {
                return false;
            }
        });
    }

    @Test
    void aSlowRedisIsCutOffInsteadOfSlowingEveryRequest() throws Exception {
        Event e = event();
        cache.toxics().latency("slow", ToxicDirection.DOWNSTREAM, 3_000);
        for (int i = 0; i < 6; i++) {
            reserve(customer(), e.getId(), seats(e.getId()).subList(i, i + 1), key());
        }
        assertThat(breakers.of(Breakers.REDIS).getState().name()).isIn("OPEN", "HALF_OPEN");
        eventually("requests stop paying for the timeout", () -> {
            long began = System.nanoTime();
            int status = reserve(customer(), e.getId(), List.of(seats(e.getId()).get((int) (System.nanoTime() % 80) + 10)), key()).status();
            return status < 500 && Duration.ofNanos(System.nanoTime() - began).toMillis() < 400;
        });
        assertBooksBalance(e.getId());
    }

    @Test
    void aDatabaseOutageRefusesSalesAndLeavesNoHalfBooking() throws Exception {
        Event e = event();
        Customer c = customer();
        String reservation = reserve(c, e.getId(), seats(e.getId()).subList(0, 2), key()).text("id");
        String payment = startPayment(c, reservation).text("id");
        List<Customer> others = List.of(customer(), customer(), customer(), customer());
        long seat = seats(e.getId()).get(5);

        database.disable();
        List<Callable<Integer>> attempts = new ArrayList<>();
        others.forEach(o -> attempts.add(() -> reserve(o, e.getId(), List.of(seat), key()).status()));
        attempts.add(() -> pay(c, payment, "APPROVE").status());
        assertThat(together(attempts)).allMatch(s -> s == 503);
        database.enable();

        eventually("the database is used again", () -> pay(c, payment, "APPROVE").status() == 200);
        assertThat(get("/api/payments/" + payment, c).text("status")).isEqualTo("SUCCEEDED");
        assertThat(reserve(others.getFirst(), e.getId(), List.of(seat), key()).status()).as("no claim is left behind").isEqualTo(201);
        assertBooksBalance(e.getId());
    }

    @Test
    void aFrozenBrokerDelaysMessagesButNotSales() {
        Event e = event();
        Customer c = customer();
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            long began = System.nanoTime();
            assertThat(book(c, e.getId(), seats(e.getId()).subList(0, 2))).isNotNull();
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(3));
            assertThat(count("FROM outbox_events WHERE payload->'data'->>'userId' = ? AND published_at IS NULL", c.id().toString())).isPositive();
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        eventually("the backlog is delivered", () -> count("FROM outbox_events WHERE payload->'data'->>'userId' = ? AND published_at IS NULL", c.id().toString()) == 0);
        eventually("the customer is told once", () -> count("FROM notifications WHERE user_id = ?", c.id()) == 1);
        assertBooksBalance(e.getId());
    }
}

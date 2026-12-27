package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = "seatrush.lab.enabled=true")
class LabIT extends IntegrationTest {
    private static Map<String, Object> config(Object... changes) {
        Map<String, Object> m = new LinkedHashMap<>(Map.of("users", 60, "seats", 20, "arrivalSeconds", 2, "waitingRoom", false, "declinePercent", 20,
                "latePaymentPercent", 10, "abandonPercent", 10, "duplicatePercent", 50, "faults", List.of()));
        m.put("faultAfterSeconds", 1);
        m.put("faultSeconds", 3);
        for (int i = 0; i < changes.length; i += 2) {
            m.put((String) changes[i], changes[i + 1]);
        }
        return m;
    }

    private JsonNode finished(Customer admin, String id) {
        JsonNode[] last = new JsonNode[1];
        for (int i = 0; i < 120; i++) {
            last[0] = get("/api/admin/lab/runs/" + id, admin).body();
            if (!"RUNNING".equals(last[0].get("run").get("status").asString())) {
                return last[0];
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Still running: " + last[0].get("run"));
    }

    @Test
    void anExperimentSellsOutThroughFaultsAndCleansUpAfterItself() {
        Customer admin = administrator();
        long before = count("FROM events");
        Reply started = post("/api/admin/lab/runs", admin, config("faults", List.of("REDIS_DOWN", "BROKER_DOWN")));
        assertThat(started.status()).as(String.valueOf(started.body())).isEqualTo(202);
        assertThat(post("/api/admin/lab/runs", admin, config()).code()).isEqualTo("LAB_BUSY");

        JsonNode run = finished(admin, started.text("id"));
        JsonNode result = run.get("run").get("result");
        assertThat(run.get("run").get("status").asString()).as(String.valueOf(run.get("run"))).isEqualTo("PASSED");
        assertThat(result.get("seats").get("sold").asInt()).isEqualTo(20);
        assertThat(result.get("counts").get("TICKETS").asInt()).isEqualTo(20);
        assertThat(result.get("counts").get("DUPLICATES_SENT").asInt()).isPositive();
        assertThat(result.get("faultApplied").asBoolean()).isTrue();
        assertThat(result.get("peakOutbox").asInt()).isPositive();
        assertThat(result.get("errors")).isEmpty();
        assertThat(result.get("latency").get("all").get("count").asLong()).as("every request is in the histogram").isEqualTo(result.get("requests").asLong());
        assertThat(run.get("samples").size()).isGreaterThan(5);

        eventually("the throwaway event and its customers are gone", () -> count("FROM events") == before && count("FROM users WHERE email LIKE 'lab-%'") == 0);
        assertThat(count("FROM venues WHERE layout = 'LAB'")).isZero();
        assertThat(count("FROM dead_letters WHERE payload LIKE '%Lab %'")).isZero();
    }

    @Test
    void anExperimentWithAWaitingRoomCanBeStopped() {
        Customer admin = administrator();
        String id = post("/api/admin/lab/runs", admin, config("waitingRoom", true, "users", 400, "seats", 200, "arrivalSeconds", 30)).text("id");
        eventually("measurements arrive", () -> get("/api/admin/lab/runs/" + id, admin).body().get("samples").size() > 3);
        assertThat(get("/api/admin/lab/runs/" + id + "?received=3", admin).body().get("samples").get(0).get("ms").asInt()).isGreaterThan(1_500);
        assertThat(call(HttpMethod.POST, "/api/admin/lab/runs/" + id + "/stop", admin, null).status()).isEqualTo(204);
        assertThat(finished(admin, id).get("run").get("status").asString()).isEqualTo("STOPPED");
    }

    @Test
    void onlyAdministratorsMayRunItAndOnlyWithinItsLimits() {
        assertThat(post("/api/admin/lab/runs", customer(), config()).status()).isEqualTo(403);
        assertThat(get("/api/admin/lab", null).status()).isEqualTo(401);
        Customer admin = administrator();
        assertThat(post("/api/admin/lab/runs", admin, config("users", 50_000)).status()).isEqualTo(400);
        assertThat(post("/api/admin/lab/runs", admin, config("seats", 15)).code()).isEqualTo("LAB_CONFIG");
        assertThat(post("/api/admin/lab/runs", admin, config("declinePercent", 50, "abandonPercent", 50, "latePaymentPercent", 10)).code()).isEqualTo("LAB_CONFIG");
    }
}

package com.seatrush.common;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OverloadFilterTest {
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @Test
    void refusesBrowsersFirstThenBuyersAndRecovers() throws Exception {
        SeatRushProperties props = Mockito.mock(SeatRushProperties.class);
        Mockito.when(props.maxConcurrentRequests()).thenReturn(3);
        OverloadFilter filter = new OverloadFilter(props, metrics);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch busy = new CountDownLatch(3);
        List<Thread> slow = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            slow.add(Thread.startVirtualThread(() -> {
                try {
                    filter.doFilter(request("/api/events"), new MockHttpServletResponse(), (q, s) -> {
                        busy.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();

        MockHttpServletResponse browsing = send(filter, "/api/queue/1");
        assertThat(browsing.getStatus()).isEqualTo(503);
        assertThat(browsing.getHeader("Retry-After")).isNotBlank();
        assertThat(send(filter, "/api/payments").getStatus()).isEqualTo(200);
        assertThat(send(filter, "/actuator/health").getStatus()).isEqualTo(200);

        release.countDown();
        for (Thread t : slow) {
            t.join();
        }
        assertThat(send(filter, "/api/queue/1").getStatus()).isEqualTo(200);
        assertThat(metrics.counter("seatrush.requests.shed").count()).isEqualTo(1);
    }

    private static MockHttpServletRequest request(String path) {
        return new MockHttpServletRequest("GET", path);
    }

    private static MockHttpServletResponse send(OverloadFilter filter, String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request(path), response, new MockFilterChain());
        return response;
    }
}

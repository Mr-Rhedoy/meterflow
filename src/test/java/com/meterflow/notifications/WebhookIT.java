package com.meterflow.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.notifications.internal.WebhookService;
import com.meterflow.notifications.internal.WebhookSigner;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WebhookIT extends IntegrationTest {

    @Autowired WebhookService webhooks;

    HttpServer server;
    final AtomicInteger failuresLeft = new AtomicInteger();
    final List<Map<String, String>> received = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startReceiver() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(Map.of("event", ex.getRequestHeaders().getFirst("MeterFlow-Event"),
                    "signature", ex.getRequestHeaders().getFirst("MeterFlow-Signature"), "body", body));
            int code = failuresLeft.getAndDecrement() > 0 ? 500 : 200;
            ex.sendResponseHeaders(code, -1);
            ex.close();
        });
        server.start();
        standardMetrics();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void signsRetriesWithBackoffLogsEveryAttemptAndReplays() {
        var ep = webhooks.register("http://127.0.0.1:" + server.getAddress().getPort() + "/hook", "whsec_test", "invoice.finalised,payment.failed");
        var p = plan("p", CurrencyCode.BDT, 0, """
                {"charges":[{"type":"flat_fee","amount":"1000"}]}""");
        customerOn("c1", p, day(3, 1), null);
        failuresLeft.set(2);
        runBilling(day(4, 1)); // invoice.finalised + payment.failed (no payment method)

        assertThat(webhooks.dispatchDue()).isEqualTo(2);   // both fail (500)
        var finalised = webhooks.deliveries().stream().filter(d -> d.get("eventType").equals("invoice.finalised")).findFirst().orElseThrow();
        UUID id = (UUID) finalised.get("id");
        assertThat(webhooks.delivery(id).get("status")).isEqualTo("PENDING");
        assertThat(webhooks.dispatchDue()).isZero();       // backoff: not due yet
        clock.advance(Duration.ofSeconds(31));
        webhooks.dispatchDue();
        clock.advance(Duration.ofSeconds(61));
        webhooks.dispatchDue();
        var d = webhooks.delivery(id);
        assertThat(d.get("status")).isEqualTo("DELIVERED");
        assertThat((List<?>) d.get("attemptLog")).hasSizeGreaterThanOrEqualTo(2);

        var sample = received.get(received.size() - 1);
        assertThat(WebhookSigner.verify("whsec_test", sample.get("signature"), sample.get("body"))).isTrue();
        assertThat(WebhookSigner.verify("wrong-secret", sample.get("signature"), sample.get("body"))).isFalse();

        int before = received.size();
        var replayed = webhooks.replay(id);
        assertThat(received).hasSize(before + 1);
        boolean anyManual = ((List<?>) replayed.get("attemptLog")).stream()
                .anyMatch(a -> Boolean.TRUE.equals(((Map<?, ?>) a).get("manual")));
        assertThat(anyManual).isTrue();
        assertThat(ep.get("secret")).isEqualTo("whsec_test");
    }

    @Test
    void backoffDoublesAndIsCapped() {
        assertThat(webhooks.deliveries()).isEmpty();
        var backoff = (java.util.function.IntFunction<Duration>) n -> {
            try {
                var m = WebhookService.class.getDeclaredMethod("backoff", int.class);
                m.setAccessible(true);
                return (Duration) m.invoke(webhooks, n);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
        assertThat(backoff.apply(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(backoff.apply(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(backoff.apply(5)).isEqualTo(Duration.ofMinutes(8));
        assertThat(backoff.apply(30)).isEqualTo(Duration.ofHours(6));
    }
}

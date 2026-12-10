package com.meterflow.metering;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

class IngestionIT extends IntegrationTest {

    @Autowired TestRestTemplate http;

    @BeforeEach
    void setUp() {
        standardMetrics();
        var p = plan("p", CurrencyCode.BDT, 0, """
                {"charges":[{"type":"per_unit","metric":"api_calls","unitPrice":"1"}]}""");
        customerOn("acme", p, T0, null);
        clock.set(T0.plusSeconds(86400));
    }

    Map<String, Object> json(String key, String customer, String metric, String timestamp) {
        return Map.of("customerId", customer, "metric", metric, "quantity", 5, "timestamp", timestamp,
                "idempotencyKey", key, "properties", Map.of("region", "ap-south"));
    }

    @Test
    void batchApiIgnoresDuplicatesAndRejectsBadEventsIndividually() {
        String ts = T0.plusSeconds(3600).toString();
        var body = Map.of("events", List.of(
                json("e1", "acme", "api_calls", ts),
                json("e2", "acme", "api_calls", ts),
                json("e1", "acme", "api_calls", ts),                         // duplicate inside the batch
                json("e3", "nobody", "api_calls", ts),                       // unknown customer
                json("e4", "acme", "no_such_metric", ts),                    // unknown metric
                json("e5", "acme", "api_calls", T0.plusSeconds(99 * 86400).toString()))); // future
        var r = http.postForEntity("/api/v1/events/batch", body, IngestionResult.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(r.getBody().accepted()).isEqualTo(2);
        assertThat(r.getBody().duplicates()).isEqualTo(1);
        assertThat(r.getBody().rejected()).extracting(IngestionResult.Rejection::reason)
                .containsExactly("unknown customer nobody", "unknown metric no_such_metric", "timestamp is in the future");

        var again = http.postForEntity("/api/v1/events/batch", Map.of("events", List.of(json("e1", "acme", "api_calls", ts))),
                IngestionResult.class);
        assertThat(again.getBody().duplicates()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from usage_event", Long.class)).isEqualTo(2);
    }

    @Test
    void acceptsAThousandEventsAndRefusesMore() {
        List<Map<String, Object>> events = new ArrayList<>();
        for (int i = 0; i < 1001; i++) events.add(json("bulk-" + i, "acme", "api_calls", T0.plusSeconds(i).toString()));
        var tooMany = http.postForEntity("/api/v1/events/batch", Map.of("events", events), Map.class);
        assertThat(tooMany.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var ok = http.postForEntity("/api/v1/events/batch", Map.of("events", events.subList(0, 1000)), IngestionResult.class);
        assertThat(ok.getBody().accepted()).isEqualTo(1000);
    }

    @Test
    void queueWorkerConsumesEachEventOnceAndPublishesUsageRecorded() {
        ingest(List.of(event("acme", "api_calls", "1", T0), event("acme", "api_calls", "2", T0)));
        assertThat(worker.processBatch()).isEqualTo(2);
        assertThat(worker.processBatch()).isZero();
        awaitEvents();
        assertThat(jdbc.queryForObject("select count(*) from event_publication where event_type like '%UsageRecorded'",
                Long.class)).isEqualTo(1);
    }

    @Test
    void sameKeyForDifferentCustomersIsNotADuplicate() {
        customers.create("globex", "Globex", null, null);
        var a = new UsageEventInput("acme", "api_calls", BigDecimal.ONE, T0, "shared-key", Map.of());
        var b = new UsageEventInput("globex", "api_calls", BigDecimal.ONE, T0, "shared-key", Map.of());
        assertThat(ingestion.ingest(List.of(a, b)).accepted()).isEqualTo(2);
    }
}

package com.meterflow.metering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.meterflow.catalogue.PlanVersionView;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.test.context.TestPropertySource;

/**
 * Kafka transport end to end: API -> topic -> consumer -> usage_event. Runs only when a broker is
 * reachable on localhost:9092 (docker compose up kafka); skipped otherwise.
 */
@EnabledIf("brokerAvailable")
@TestPropertySource(properties = {
        "meterflow.ingestion.transport=kafka",
        "meterflow.ingestion.kafka.topic=meterflow.usage-events.it",
        "spring.kafka.consumer.auto-offset-reset=earliest"})
class KafkaIngestionIT extends IntegrationTest {

    static boolean brokerAvailable() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("localhost", 9092), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void eventsGoThroughKafkaAndRedeliveriesAreStoredOnce() {
        standardMetrics();
        PlanVersionView p = plan("p", CurrencyCode.BDT, 0, """
                {"charges":[{"type":"per_unit","name":"API calls","metric":"api_calls","unitPrice":"1"}]}""");
        customerOn("k1", p, day(3, 1), null);
        clock.set(day(3, 10));
        List<UsageEventInput> batch = new ArrayList<>();
        for (int i = 0; i < 500; i++) batch.add(event("k1", "api_calls", "2", day(3, 9)));

        var first = ingestion.ingest(batch);
        var resent = ingestion.ingest(batch);                       // client retry: same keys again
        assertThat(first.transport()).isEqualTo("kafka");
        assertThat(first.queued()).isEqualTo(500);
        assertThat(resent.queued()).isEqualTo(500);

        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.queryForObject("select count(*) from usage_event where customer_id = 'k1'", Long.class) == 500);
        // give any redelivery a moment, then check nothing was stored twice
        await().pollDelay(Duration.ofSeconds(2)).until(() -> true);
        assertThat(jdbc.queryForObject("select count(*) from usage_event where customer_id = 'k1'", Long.class)).isEqualTo(500);
        assertThat(jdbc.queryForObject("select sum(quantity) from usage_event where customer_id = 'k1'", java.math.BigDecimal.class))
                .isEqualByComparingTo("1000");
    }
}

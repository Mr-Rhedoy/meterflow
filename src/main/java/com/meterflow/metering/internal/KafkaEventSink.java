package com.meterflow.metering.internal;

import com.meterflow.shared.ApiException;
import com.meterflow.shared.Json;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Kafka transport: the API validates the batch, publishes every valid event to the
 * {@code meterflow.usage-events} topic (key = customer id, so one customer's events stay in order on
 * one partition) and waits for the broker to acknowledge (acks=all, idempotent producer) before it
 * answers. Nothing is lost if the app dies after the 202; de-duplication happens in the consumer.
 */
@Component
@ConditionalOnProperty(name = "meterflow.ingestion.transport", havingValue = "kafka")
class KafkaEventSink implements EventSink {

    /** Wire format on the topic. receivedAt is kept so late-event rules use API arrival time. */
    record Message(String customerId, String metric, java.math.BigDecimal quantity, Instant occurredAt, String key,
                   String propertiesJson, Instant receivedAt) {
    }

    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    KafkaEventSink(KafkaTemplate<String, String> kafka, @Value("${meterflow.ingestion.kafka.topic}") String topic) {
        this.kafka = kafka;
        this.topic = topic;
    }

    @Override
    public Outcome write(List<EventStore.Row> rows, Instant receivedAt) {
        List<CompletableFuture<?>> sends = new ArrayList<>(rows.size());
        for (var r : rows) {
            var m = new Message(r.customerId(), r.metric(), r.quantity(), r.occurredAt(), r.key(), r.propertiesJson(), receivedAt);
            sends.add(kafka.send(topic, r.customerId(), Json.write(m)));
        }
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "event broker unavailable, retry the batch: " + e.getMessage());
        }
        return new Outcome(0, 0, rows.size(), "kafka");
    }

    @Configuration
    @ConditionalOnProperty(name = "meterflow.ingestion.transport", havingValue = "kafka")
    static class Topics {
        @Bean
        NewTopic usageEventsTopic(@Value("${meterflow.ingestion.kafka.topic}") String topic,
                                  @Value("${meterflow.ingestion.kafka.partitions:6}") int partitions) {
            return TopicBuilder.name(topic).partitions(partitions).replicas(1).build();
        }
    }
}

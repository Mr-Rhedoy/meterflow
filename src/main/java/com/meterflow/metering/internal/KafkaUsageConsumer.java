package com.meterflow.metering.internal;

import com.meterflow.shared.Json;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumes {@code meterflow.usage-events} in batches and appends them to the usage_event log with
 * INSERT ... ON CONFLICT DO NOTHING, so a redelivered message (consumer restart, producer retry,
 * client resending) is stored once. Offsets are committed only after the insert commits
 * (at-least-once delivery + idempotent write = effectively exactly-once). From there the normal
 * {@link IngestionWorker} feeds live spend and budget alerts.
 */
@Component
@ConditionalOnProperty(name = "meterflow.ingestion.transport", havingValue = "kafka")
class KafkaUsageConsumer {

    private static final Logger log = LoggerFactory.getLogger(KafkaUsageConsumer.class);
    private final EventStore store;

    KafkaUsageConsumer(EventStore store) {
        this.store = store;
    }

    @KafkaListener(topics = "${meterflow.ingestion.kafka.topic}", groupId = "meterflow-ingestion", batch = "true")
    @Transactional
    public void onBatch(List<ConsumerRecord<String, String>> records) {
        Map<Instant, List<EventStore.Row>> byArrival = new LinkedHashMap<>();
        for (var rec : records) {
            var m = Json.read(rec.value(), KafkaEventSink.Message.class);
            byArrival.computeIfAbsent(m.receivedAt(), k -> new ArrayList<>())
                    .add(new EventStore.Row(m.customerId(), m.metric(), m.quantity(), m.occurredAt(), m.key(), m.propertiesJson()));
        }
        int inserted = 0;
        for (var e : byArrival.entrySet()) inserted += store.insertIgnoringDuplicates(e.getValue(), e.getKey());
        log.debug("kafka batch: {} records, {} new events, {} duplicates", records.size(), inserted, records.size() - inserted);
    }
}

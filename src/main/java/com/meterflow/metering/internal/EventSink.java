package com.meterflow.metering.internal;

import java.time.Instant;
import java.util.List;

/**
 * Where validated events go. {@link DatabaseEventSink} (default) appends straight to the
 * usage_event log; {@link KafkaEventSink} ({@code meterflow.ingestion.transport=kafka}) publishes to
 * a Kafka topic and {@link KafkaUsageConsumer} writes them to the log.
 */
interface EventSink {

    /** Result of a write: how many rows were stored now, or how many were queued for later. */
    record Outcome(int inserted, int duplicates, int queued, String transport) {
    }

    Outcome write(List<EventStore.Row> rows, Instant receivedAt);
}

package com.meterflow.metering;

import java.util.List;

/**
 * Outcome of a batch: stored events, ignored duplicates and per-event rejections.
 * With the Kafka transport valid events are {@code queued} on the topic and de-duplicated by the
 * consumer, so {@code accepted}/{@code duplicates} are 0 in the response.
 */
public record IngestionResult(int received, int accepted, int duplicates, List<Rejection> rejected, int queued,
                              String transport) {

    public IngestionResult(int received, int accepted, int duplicates, List<Rejection> rejected) {
        this(received, accepted, duplicates, rejected, 0, "database");
    }

    public record Rejection(int index, String idempotencyKey, String reason) {
    }
}

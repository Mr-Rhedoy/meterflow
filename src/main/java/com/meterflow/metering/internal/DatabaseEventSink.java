package com.meterflow.metering.internal;

import java.time.Instant;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Default transport: one INSERT ... ON CONFLICT DO NOTHING per batch (outbox-style queue). */
@Component
@ConditionalOnProperty(name = "meterflow.ingestion.transport", havingValue = "database", matchIfMissing = true)
class DatabaseEventSink implements EventSink {

    private final EventStore store;

    DatabaseEventSink(EventStore store) {
        this.store = store;
    }

    @Override
    public Outcome write(List<EventStore.Row> rows, Instant receivedAt) {
        int inserted = store.insertIgnoringDuplicates(rows, receivedAt);
        return new Outcome(inserted, rows.size() - inserted, 0, "database");
    }
}

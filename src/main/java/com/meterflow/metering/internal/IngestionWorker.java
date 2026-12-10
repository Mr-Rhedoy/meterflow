package com.meterflow.metering.internal;

import com.meterflow.metering.UsageRecorded;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Consumer side of the outbox-backed queue. The ingestion API only appends rows; this worker
 * picks up new rows and publishes {@link UsageRecorded} through the Spring Modulith event
 * publication registry, so downstream work (live estimates, budget alerts) never slows ingestion
 * and survives restarts.
 */
@Component
public class IngestionWorker {

    private final EventStore store;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int batchSize;

    IngestionWorker(EventStore store, ApplicationEventPublisher events, TransactionTemplate tx, Clock clock,
                    @Value("${meterflow.ingestion.worker-batch:5000}") int batchSize) {
        this.store = store;
        this.events = events;
        this.tx = tx;
        this.clock = clock;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${meterflow.ingestion.worker-delay:2000}")
    public void poll() {
        while (processBatch() == batchSize) {
            // keep draining while full batches are found
        }
    }

    /** Processes one batch; returns how many events were consumed. */
    public int processBatch() {
        Integer n = tx.execute(status -> {
            int[] count = new int[1];
            var customers = store.consumeQueue(batchSize, count);
            if (count[0] > 0) events.publishEvent(new UsageRecorded(customers, count[0], clock.instant()));
            return count[0];
        });
        return n == null ? 0 : n;
    }
}

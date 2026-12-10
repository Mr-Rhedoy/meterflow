package com.meterflow.shared;

import java.time.Duration;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Re-delivers module events whose listener failed (e.g. a transient database error). Together
 * with republish-on-restart this gives at-least-once delivery between modules; listeners are
 * idempotent so a redelivery does no harm.
 */
@Component
class EventRetryScheduler {

    private final IncompleteEventPublications incomplete;

    EventRetryScheduler(IncompleteEventPublications incomplete) {
        this.incomplete = incomplete;
    }

    @Scheduled(fixedDelayString = "${meterflow.events.retry-interval:60000}")
    void resubmit() {
        incomplete.resubmitIncompletePublicationsOlderThan(Duration.ofMinutes(1));
    }
}

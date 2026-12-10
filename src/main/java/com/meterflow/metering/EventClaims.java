package com.meterflow.metering;

import com.meterflow.shared.Period;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Write side used by the billing run. Claiming stamps unbilled events with the invoice id inside
 * the invoice's own transaction, which is what makes "every event billed exactly once" hold even
 * when a run crashes and restarts.
 */
public interface EventClaims {

    /** Claims all unclaimed events of the customer that occurred before {@code before}. */
    Claim claimUnbilled(String customerId, Instant before, UUID invoiceId);

    /**
     * Classifies claimed events: those in {@code current} become BILLED; those in an earlier billed
     * period become ADJUSTMENT if they arrived within {@code grace} of that period's end, else
     * EXPIRED; anything else (trial, before the subscription) becomes UNBILLABLE.
     */
    void classify(UUID invoiceId, Period current, List<Period> earlierPeriods, Duration grace);

    record Claim(long count, Instant earliestOccurredAt) {
    }
}

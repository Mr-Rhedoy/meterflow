package com.meterflow.subscriptions;

import com.meterflow.shared.CurrencyCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SubscriptionView(UUID id, String customerId, UUID planVersionId, CurrencyCode currency,
                               SubscriptionStatus status, Instant startedAt, Instant trialEnd, boolean autoConvert,
                               Instant currentPeriodStart, Instant currentPeriodEnd, boolean billingActive,
                               UUID pendingPlanVersionId, boolean cancelAtPeriodEnd, Instant endedAt,
                               List<Phase> phases, List<Pause> pauses) {

    public record Phase(UUID planVersionId, Instant startsAt, Instant endsAt) {
    }

    public record Pause(Instant startsAt, Instant endsAt) {
    }
}

package com.meterflow.subscriptions.internal;

import com.meterflow.shared.CurrencyCode;
import com.meterflow.subscriptions.SubscriptionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "subscription")
class SubscriptionEntity {
    @Id
    UUID id;
    @Column(name = "customer_id")
    String customerId;
    @Column(name = "plan_version_id")
    UUID planVersionId;
    @Enumerated(EnumType.STRING)
    CurrencyCode currency;
    @Enumerated(EnumType.STRING)
    SubscriptionStatus status;
    @Column(name = "started_at")
    Instant startedAt;
    @Column(name = "trial_end")
    Instant trialEnd;
    @Column(name = "auto_convert")
    boolean autoConvert;
    @Column(name = "anchor_day")
    int anchorDay;
    @Column(name = "current_period_start")
    Instant currentPeriodStart;
    @Column(name = "current_period_end")
    Instant currentPeriodEnd;
    @Column(name = "billing_active")
    boolean billingActive;
    @Column(name = "pending_plan_version_id")
    UUID pendingPlanVersionId;
    @Column(name = "cancel_at_period_end")
    boolean cancelAtPeriodEnd;
    @Column(name = "ended_at")
    Instant endedAt;
    @Version
    long version;
    @Column(name = "created_at")
    Instant createdAt;

    /** State pattern: behaviour depends on the current status. */
    SubscriptionState state() {
        return SubscriptionState.of(status);
    }
}

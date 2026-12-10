package com.meterflow.subscriptions.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "subscription_phase")
class PhaseEntity {
    @Id
    UUID id;
    @Column(name = "subscription_id")
    UUID subscriptionId;
    @Column(name = "plan_version_id")
    UUID planVersionId;
    @Column(name = "starts_at")
    Instant startsAt;
    @Column(name = "ends_at")
    Instant endsAt;

    static PhaseEntity of(UUID sub, UUID plan, Instant start) {
        var p = new PhaseEntity();
        p.id = UUID.randomUUID();
        p.subscriptionId = sub;
        p.planVersionId = plan;
        p.startsAt = start;
        return p;
    }
}

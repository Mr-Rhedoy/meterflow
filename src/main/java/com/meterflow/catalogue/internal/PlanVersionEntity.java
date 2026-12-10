package com.meterflow.catalogue.internal;

import com.meterflow.shared.CurrencyCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Immutable
@Table(name = "plan_version")
class PlanVersionEntity {
    @Id
    UUID id;
    @Column(name = "plan_code")
    String planCode;
    int version;
    @Enumerated(EnumType.STRING)
    CurrencyCode currency;
    @Column(name = "trial_days")
    int trialDays;
    @JdbcTypeCode(SqlTypes.JSON)
    String definition;
    @Column(name = "created_at")
    Instant createdAt;
}

package com.meterflow.catalogue.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "plan")
class PlanEntity {
    @Id
    String code;
    String name;
    @Column(name = "created_at")
    Instant createdAt;
}

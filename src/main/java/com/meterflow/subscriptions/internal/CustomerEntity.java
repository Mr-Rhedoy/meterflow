package com.meterflow.subscriptions.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "customer")
class CustomerEntity {
    @Id
    String id;
    String name;
    String email;
    @Column(name = "tax_rule_code")
    String taxRuleCode;
    @Column(name = "created_at")
    Instant createdAt;
}

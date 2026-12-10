package com.meterflow.payments.internal;

import com.meterflow.payments.AccountStatus;
import com.meterflow.shared.CurrencyCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_method")
class PaymentMethod {
    @Id
    @Column(name = "customer_id")
    String customerId;
    String token;
    @Column(name = "updated_at")
    Instant updatedAt;
}

@Entity
@Table(name = "payment_attempt")
class PaymentAttempt {
    @Id
    UUID id;
    @Column(name = "invoice_id")
    UUID invoiceId;
    @Column(name = "customer_id")
    String customerId;
    BigDecimal amount;
    @Enumerated(EnumType.STRING)
    CurrencyCode currency;
    @Column(name = "attempt_no")
    int attemptNo;
    boolean succeeded;
    @Column(name = "failure_reason")
    String failureReason;
    @Column(name = "attempted_at")
    Instant attemptedAt;
}

@Entity
@Table(name = "dunning_case")
class DunningCase {
    enum State { RETRYING, PAST_DUE, SUSPENDED, RESOLVED }

    @Id
    UUID id;
    @Column(name = "invoice_id")
    UUID invoiceId;
    @Column(name = "customer_id")
    String customerId;
    @Enumerated(EnumType.STRING)
    State state;
    @Column(name = "first_failed_at")
    Instant firstFailedAt;
    @Column(name = "retries_done")
    int retriesDone;
    @Column(name = "next_action_at")
    Instant nextActionAt;
    @Column(name = "resolved_at")
    Instant resolvedAt;
    @Version
    long version;

    DunningState behaviour() {
        return DunningState.of(state);
    }
}

@Entity
@Table(name = "account_standing")
class AccountStanding {
    @Id
    @Column(name = "customer_id")
    String customerId;
    @Enumerated(EnumType.STRING)
    AccountStatus status;
    @Column(name = "updated_at")
    Instant updatedAt;
    @Version
    long version;
}

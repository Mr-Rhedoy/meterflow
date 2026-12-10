package com.meterflow.invoicing.internal;

import com.meterflow.shared.CurrencyCode;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Embeddable
record WalletId(@Column(name = "customer_id") String customerId,
                @Enumerated(EnumType.STRING) @Column(name = "currency") CurrencyCode currency) implements Serializable {
}

@Entity
@Table(name = "credit_wallet")
class CreditWallet {
    @EmbeddedId
    WalletId id;
    BigDecimal balance;
    @Version
    long version;
}

@Entity
@Table(name = "credit_ledger")
class CreditLedgerEntry {
    @Id
    UUID id;
    @Column(name = "customer_id")
    String customerId;
    @Enumerated(EnumType.STRING)
    CurrencyCode currency;
    BigDecimal amount;
    String reason;
    @Column(name = "invoice_id")
    UUID invoiceId;
    @Column(name = "created_at")
    Instant createdAt;
}

@Entity
@Table(name = "credit_note")
class CreditNote {
    @Id
    UUID id;
    String number;
    @Column(name = "invoice_id")
    UUID invoiceId;
    BigDecimal amount;
    String reason;
    @Column(name = "refunded_to_wallet")
    boolean refundedToWallet;
    @Column(name = "created_at")
    Instant createdAt;
}

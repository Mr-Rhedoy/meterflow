package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.InvoiceStatus;
import com.meterflow.invoicing.LineKind;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Json;
import com.meterflow.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "invoice")
public class Invoice {
    @Id
    UUID id;
    String number;
    @Column(name = "customer_id")
    String customerId;
    @Column(name = "subscription_id")
    UUID subscriptionId;
    @Column(name = "plan_version_id")
    UUID planVersionId;
    @Column(name = "period_start")
    Instant periodStart;
    @Column(name = "period_end")
    Instant periodEnd;
    @Enumerated(EnumType.STRING)
    CurrencyCode currency;
    @Enumerated(EnumType.STRING)
    InvoiceStatus status;
    @Column(name = "tax_rule_code")
    String taxRuleCode;
    @Column(name = "tax_rule_name")
    String taxRuleName;
    @Column(name = "tax_rate")
    BigDecimal taxRate;
    BigDecimal subtotal;
    @Column(name = "tax_total")
    BigDecimal taxTotal;
    BigDecimal total;
    @Column(name = "credits_applied")
    BigDecimal creditsApplied;
    @Column(name = "credit_notes_total")
    BigDecimal creditNotesTotal;
    @Column(name = "amount_due")
    BigDecimal amountDue;
    @Column(name = "created_at")
    Instant createdAt;
    @Column(name = "finalised_at")
    Instant finalisedAt;
    @Column(name = "paid_at")
    Instant paidAt;
    @Version
    long version;

    @Transient
    List<InvoiceLine> pendingLines = List.of();

    Money money(BigDecimal v) {
        return Money.of(v, currency);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder pattern: collects header data and lines, then computes tax per line (TaxVisitor) and
     * the totals in one place so a half-built invoice can never be saved.
     */
    public static final class Builder {
        private UUID id = UUID.randomUUID();
        private String customerId;
        private UUID subscriptionId;
        private UUID planVersionId;
        private Instant periodStart;
        private Instant periodEnd;
        private CurrencyCode currency;
        private String taxRuleCode;
        private String taxRuleName;
        private BigDecimal taxRate = BigDecimal.ZERO;
        private Instant createdAt;
        private final List<InvoiceLine> lines = new ArrayList<>();

        public Builder id(UUID id) {
            this.id = id;
            return this;
        }

        public Builder customer(String customerId, UUID subscriptionId) {
            this.customerId = customerId;
            this.subscriptionId = subscriptionId;
            return this;
        }

        public Builder planVersion(UUID planVersionId) {
            this.planVersionId = planVersionId;
            return this;
        }

        public Builder period(Instant start, Instant end) {
            this.periodStart = start;
            this.periodEnd = end;
            return this;
        }

        public Builder currency(CurrencyCode currency) {
            this.currency = currency;
            return this;
        }

        public Builder taxRule(String code, String name, BigDecimal rate) {
            this.taxRuleCode = code;
            this.taxRuleName = name;
            this.taxRate = rate == null ? BigDecimal.ZERO : rate;
            return this;
        }

        public Builder createdAt(Instant at) {
            this.createdAt = at;
            return this;
        }

        public Builder line(LineKind kind, String description, String chargeType, String metricCode,
                            BigDecimal quantity, Long eventCount, Money amount, Instant usageFrom, Instant usageTo,
                            Object priceRule, Object calculation) {
            var l = new InvoiceLine();
            l.id = UUID.randomUUID();
            l.kind = kind;
            l.description = description;
            l.chargeType = chargeType;
            l.metricCode = metricCode;
            l.quantity = quantity;
            l.eventCount = eventCount;
            l.amount = amount.amount();
            l.usageFrom = usageFrom;
            l.usageTo = usageTo;
            l.priceRule = priceRule == null ? null : Json.write(priceRule);
            l.calculation = calculation == null ? null : Json.write(calculation);
            lines.add(l);
            return this;
        }

        public Invoice build() {
            Objects.requireNonNull(customerId, "customer");
            Objects.requireNonNull(subscriptionId, "subscription");
            Objects.requireNonNull(periodStart, "period");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(planVersionId, "plan version");
            var inv = new Invoice();
            inv.id = id;
            inv.customerId = customerId;
            inv.subscriptionId = subscriptionId;
            inv.planVersionId = planVersionId;
            inv.periodStart = periodStart;
            inv.periodEnd = periodEnd;
            inv.currency = currency;
            inv.status = InvoiceStatus.DRAFT;
            inv.taxRuleCode = taxRuleCode;
            inv.taxRuleName = taxRuleName;
            inv.taxRate = taxRate;
            inv.createdAt = createdAt;
            var tax = new TaxVisitor(taxRate, currency);
            Money subtotal = Money.zero(currency);
            Money taxTotal = Money.zero(currency);
            int pos = 1;
            for (var l : lines) {
                l.invoiceId = id;
                l.position = pos++;
                l.taxAmount = l.accept(tax);
                subtotal = subtotal.plus(Money.of(l.amount, currency));
                taxTotal = taxTotal.plus(Money.of(l.taxAmount, currency));
            }
            inv.subtotal = subtotal.amount();
            inv.taxTotal = taxTotal.amount();
            inv.total = subtotal.plus(taxTotal).amount();
            inv.creditsApplied = BigDecimal.ZERO.setScale(2);
            inv.creditNotesTotal = BigDecimal.ZERO.setScale(2);
            inv.amountDue = inv.total.max(BigDecimal.ZERO.setScale(2));
            inv.pendingLines = List.copyOf(lines);
            return inv;
        }
    }

    public UUID id() {
        return id;
    }

    public InvoiceStatus status() {
        return status;
    }
}

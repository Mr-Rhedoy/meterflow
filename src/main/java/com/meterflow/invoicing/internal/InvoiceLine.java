package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.LineKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "invoice_line")
public class InvoiceLine {
    @Id
    UUID id;
    @Column(name = "invoice_id")
    UUID invoiceId;
    int position;
    @Enumerated(EnumType.STRING)
    LineKind kind;
    String description;
    @Column(name = "charge_type")
    String chargeType;
    @Column(name = "metric_code")
    String metricCode;
    BigDecimal quantity;
    @Column(name = "event_count")
    Long eventCount;
    BigDecimal amount;
    @Column(name = "tax_amount")
    BigDecimal taxAmount;
    @Column(name = "usage_from")
    Instant usageFrom;
    @Column(name = "usage_to")
    Instant usageTo;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "price_rule")
    String priceRule;
    @JdbcTypeCode(SqlTypes.JSON)
    String calculation;

    /** Visitor double dispatch on the line kind. */
    public <R> R accept(InvoiceLineVisitor<R> v) {
        return switch (kind) {
            case FIXED -> v.visitFixed(this);
            case USAGE -> v.visitUsage(this);
            case ADJUSTMENT -> v.visitAdjustment(this);
            case MINIMUM -> v.visitMinimum(this);
            case INFO -> v.visitInfo(this);
        };
    }

    public LineKind kind() {
        return kind;
    }

    public String description() {
        return description;
    }

    public BigDecimal amount() {
        return amount;
    }

    public BigDecimal taxAmount() {
        return taxAmount;
    }

    public BigDecimal quantity() {
        return quantity;
    }

    public Long eventCount() {
        return eventCount;
    }

    public String metricCode() {
        return metricCode;
    }

    public String chargeType() {
        return chargeType;
    }
}

package com.meterflow.invoicing.internal;

import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Money;
import java.math.BigDecimal;

/**
 * Visitor that computes tax per line with the configured tax rule (e.g. VAT 15%), rounded per
 * line to the paisa. Informational lines carry no tax.
 */
public class TaxVisitor implements InvoiceLineVisitor<BigDecimal> {

    private final BigDecimal rate;
    private final CurrencyCode currency;

    public TaxVisitor(BigDecimal rate, CurrencyCode currency) {
        this.rate = rate == null ? BigDecimal.ZERO : rate;
        this.currency = currency;
    }

    private BigDecimal taxed(InvoiceLine l) {
        return Money.of(l.amount.multiply(rate), currency).amount();
    }

    public BigDecimal visitFixed(InvoiceLine l) {
        return taxed(l);
    }

    public BigDecimal visitUsage(InvoiceLine l) {
        return taxed(l);
    }

    public BigDecimal visitAdjustment(InvoiceLine l) {
        return taxed(l);
    }

    public BigDecimal visitMinimum(InvoiceLine l) {
        return taxed(l);
    }

    public BigDecimal visitInfo(InvoiceLine l) {
        return Money.zero(currency).amount();
    }
}

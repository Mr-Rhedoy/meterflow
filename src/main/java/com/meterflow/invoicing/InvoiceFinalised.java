package com.meterflow.invoicing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Published (via the event publication registry) when a draft invoice is finalised. */
public record InvoiceFinalised(UUID invoiceId, String number, String customerId, CurrencyCode currency,
                               BigDecimal total, BigDecimal amountDue, Instant periodStart, Instant periodEnd,
                               Instant finalisedAt) {
}

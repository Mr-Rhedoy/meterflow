package com.meterflow.invoicing;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record InvoiceView(UUID id, String number, String customerId, UUID subscriptionId, UUID planVersionId,
                          Instant periodStart, Instant periodEnd, CurrencyCode currency, InvoiceStatus status,
                          String taxRuleCode, String taxRuleName, BigDecimal taxRate,
                          BigDecimal subtotal, BigDecimal taxTotal, BigDecimal total, BigDecimal creditsApplied,
                          BigDecimal creditNotesTotal, BigDecimal amountDue, Instant createdAt, Instant finalisedAt,
                          Instant paidAt, List<Line> lines) {

    public record Line(UUID id, int position, LineKind kind, String description, String chargeType,
                       String metricCode, BigDecimal quantity, Long eventCount, BigDecimal amount,
                       BigDecimal taxAmount, String taxRule, Instant usageFrom, Instant usageTo,
                       JsonNode priceRule, JsonNode calculation) {
    }
}

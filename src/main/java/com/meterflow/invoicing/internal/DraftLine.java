package com.meterflow.invoicing.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.invoicing.LineKind;
import com.meterflow.shared.Money;
import java.math.BigDecimal;
import java.time.Instant;

/** A computed, not yet persisted invoice line. */
public record DraftLine(LineKind kind, String description, String chargeType, String metricCode, BigDecimal quantity,
                        Long eventCount, Money amount, Instant usageFrom, Instant usageTo, JsonNode priceRule,
                        Object calculation) {
}

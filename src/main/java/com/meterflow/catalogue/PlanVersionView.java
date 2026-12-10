package com.meterflow.catalogue;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.shared.CurrencyCode;
import java.time.Instant;
import java.util.UUID;

/** An immutable version of a plan. Editing a plan creates a new version (FR10). */
public record PlanVersionView(UUID id, String planCode, String planName, int version, CurrencyCode currency,
                              int trialDays, JsonNode definition, Instant createdAt) {
}

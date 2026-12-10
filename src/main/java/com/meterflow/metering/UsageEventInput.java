package com.meterflow.metering;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/** One raw usage event as sent by a client. */
public record UsageEventInput(String customerId, String metric, BigDecimal quantity, Instant timestamp,
                              String idempotencyKey, Map<String, Object> properties) {
}

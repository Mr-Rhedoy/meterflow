package com.meterflow.invoicing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;

/** A customer's estimated spend crossed 50%, 80% or 100% of their budget this period. */
public record UsageThresholdReached(String customerId, int thresholdPercent, BigDecimal budget,
                                    BigDecimal estimate, CurrencyCode currency, Instant periodStart, Instant at) {
}

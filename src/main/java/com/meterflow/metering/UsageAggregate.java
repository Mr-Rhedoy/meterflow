package com.meterflow.metering;

import java.math.BigDecimal;

/** Aggregated quantity of a metric plus the number of events behind it. */
public record UsageAggregate(String metricCode, BigDecimal quantity, long eventCount) {

    public static UsageAggregate empty(String metricCode) {
        return new UsageAggregate(metricCode, BigDecimal.ZERO, 0);
    }
}

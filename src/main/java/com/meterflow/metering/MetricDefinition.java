package com.meterflow.metering;

import java.util.Map;

/**
 * A billable metric: which events count (metric code + property filters) and how they aggregate.
 * Filter values may be a single string or a list of allowed strings.
 */
public record MetricDefinition(String code, String name, Aggregation aggregation, String fieldName,
                               Map<String, Object> filters) {

    public MetricDefinition {
        filters = filters == null ? Map.of() : Map.copyOf(filters);
    }
}

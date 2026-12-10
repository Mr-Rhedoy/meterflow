package com.meterflow.metering;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Read side of metering: aggregate a metric over a scope, and sample events for tracing. */
public interface UsageQuery {

    UsageAggregate aggregate(String metricCode, UsageScope scope);

    List<EventSample> sample(String metricCode, UsageScope scope, int limit);

    /** Most recent events (by arrival), optionally for one customer. */
    List<RecentEvent> recent(String customerId, int limit);

    record RecentEvent(long id, String customerId, String metric, java.math.BigDecimal quantity, Instant occurredAt,
                       Instant receivedAt, String idempotencyKey, Map<String, Object> properties, boolean processed,
                       java.util.UUID invoiceId, String billingStatus) {
    }

    /** Count of events per billing status claimed by an invoice. */
    Map<String, Long> statusCounts(java.util.UUID invoiceId);

    record EventSample(long id, String idempotencyKey, java.math.BigDecimal quantity, Instant occurredAt,
                       Instant receivedAt, String billingStatus, Map<String, Object> properties) {
    }
}

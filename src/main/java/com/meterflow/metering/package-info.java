/**
 * Metering: ingests raw usage events (idempotent, batch of up to 1,000), stores them as an
 * append-only log that doubles as an outbox-backed queue, and aggregates them into billable
 * metrics (sum, count, max, unique count, latest value) with property filters.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Metering")
package com.meterflow.metering;

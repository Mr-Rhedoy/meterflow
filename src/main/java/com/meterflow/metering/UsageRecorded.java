package com.meterflow.metering;

import java.time.Instant;
import java.util.Set;

/** Published by the queue worker after a batch of stored events has been consumed. */
public record UsageRecorded(Set<String> customerIds, int eventCount, Instant processedAt) {
}

package com.meterflow.invoicing;

import java.time.Instant;

public record BillingRunResult(long jobExecutionId, String status, Instant runAt, Instant startedAt, Instant endedAt,
                               long subscriptionsBilled, long invoicesFinalised, boolean restarted, String exitDescription) {
}

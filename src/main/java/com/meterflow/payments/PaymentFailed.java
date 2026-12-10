package com.meterflow.payments;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A charge attempt failed. {@code nextRetryAt} is null after the last retry. */
public record PaymentFailed(UUID invoiceId, String customerId, BigDecimal amount, CurrencyCode currency, int attemptNo,
                            String reason, Instant nextRetryAt, Instant at) {
}

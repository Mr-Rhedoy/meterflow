package com.meterflow.payments;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentSucceeded(UUID invoiceId, String customerId, BigDecimal amount, CurrencyCode currency,
                               int attemptNo, Instant at) {
}

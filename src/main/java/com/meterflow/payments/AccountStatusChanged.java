package com.meterflow.payments;

import java.time.Instant;

public record AccountStatusChanged(String customerId, AccountStatus from, AccountStatus to, String reason, Instant at) {
}

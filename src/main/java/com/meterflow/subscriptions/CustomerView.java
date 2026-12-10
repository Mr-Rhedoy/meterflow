package com.meterflow.subscriptions;

import java.time.Instant;

public record CustomerView(String id, String name, String email, String taxRuleCode, Instant createdAt) {
}

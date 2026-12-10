package com.meterflow.payments.internal;

import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/**
 * Mock payment gateway (real gateways are out of scope). Behaviour depends on the token:
 * "tok_ok" and any other token succeed, "tok_fail" always declines, "tok_insufficient" declines
 * with insufficient funds. Missing payment method also fails.
 */
@Component
class MockPaymentProvider {

    record Result(boolean success, String failureReason) {
    }

    Result charge(String customerId, String token, BigDecimal amount) {
        if (token == null) return new Result(false, "no payment method on file");
        return switch (token) {
            case "tok_fail" -> new Result(false, "card declined");
            case "tok_insufficient" -> new Result(false, "insufficient funds");
            default -> new Result(true, null);
        };
    }
}

package com.meterflow.payments.internal;

import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class PaymentsController {

    private final PaymentService payments;

    PaymentsController(PaymentService payments) {
        this.payments = payments;
    }

    record PaymentMethodRequest(String token) {
    }

    /** Mock tokens: tok_ok (succeeds), tok_fail (declined), tok_insufficient (insufficient funds). */
    @PutMapping("/customers/{id}/payment-method")
    Map<String, Object> setMethod(@PathVariable String id, @RequestBody PaymentMethodRequest r) {
        payments.setPaymentMethod(id, r.token());
        return payments.overview(id);
    }

    @GetMapping("/customers/{id}/payments")
    Map<String, Object> overview(@PathVariable String id) {
        return payments.overview(id);
    }

    @PostMapping("/invoices/{id}/pay")
    Map<String, Object> pay(@PathVariable UUID id) {
        return payments.payNow(id);
    }

    @GetMapping("/dunning")
    java.util.List<Map<String, Object>> cases() {
        return payments.allCases();
    }

    @PostMapping("/dunning/run")
    Map<String, Object> runDunning() {
        return Map.of("processed", payments.processDue());
    }
}

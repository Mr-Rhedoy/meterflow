package com.meterflow.subscriptions.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.subscriptions.ChangeTiming;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.CustomerView;
import com.meterflow.subscriptions.SubscriptionService;
import com.meterflow.subscriptions.SubscriptionView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class SubscriptionController {

    private final CustomerService customers;
    private final SubscriptionService subscriptions;
    private final PlanCatalogue catalogue;

    SubscriptionController(CustomerService customers, SubscriptionService subscriptions, PlanCatalogue catalogue) {
        this.customers = customers;
        this.subscriptions = subscriptions;
        this.catalogue = catalogue;
    }

    record CreateCustomer(String id, String name, String email, String taxRuleCode) {
    }

    record CreateSubscription(String customerId, String planCode, Integer planVersion, UUID planVersionId,
                              Instant startAt, Boolean autoConvert) {
    }

    record ChangePlan(String planCode, Integer planVersion, UUID planVersionId, ChangeTiming timing) {
    }

    record Migrate(int version, ChangeTiming timing) {
    }

    @PostMapping("/customers")
    ResponseEntity<CustomerView> createCustomer(@RequestBody CreateCustomer r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(customers.create(r.id(), r.name(), r.email(), r.taxRuleCode()));
    }

    @GetMapping("/customers")
    List<CustomerView> customers() {
        return customers.list();
    }

    @GetMapping("/customers/{id}")
    CustomerView customer(@PathVariable String id) {
        return customers.get(id);
    }

    @PutMapping("/customers/{id}/tax-rule")
    CustomerView taxRule(@PathVariable String id, @RequestParam(required = false) String code) {
        return customers.setTaxRule(id, code);
    }

    @GetMapping("/customers/{id}/subscriptions")
    List<SubscriptionView> customerSubscriptions(@PathVariable String id) {
        return subscriptions.forCustomer(id);
    }

    @PostMapping("/subscriptions")
    ResponseEntity<SubscriptionView> create(@RequestBody CreateSubscription r) {
        UUID version = resolve(r.planVersionId(), r.planCode(), r.planVersion());
        return ResponseEntity.status(HttpStatus.CREATED).body(subscriptions.create(r.customerId(), version, r.startAt(),
                r.autoConvert() == null || r.autoConvert()));
    }

    @GetMapping("/subscriptions")
    List<SubscriptionView> list(@RequestParam(required = false) com.meterflow.subscriptions.SubscriptionStatus status) {
        return subscriptions.list(status);
    }

    @GetMapping("/subscriptions/{id}")
    SubscriptionView get(@PathVariable UUID id) {
        return subscriptions.get(id);
    }

    /** Upgrade/downgrade: IMMEDIATE (prorated) or PERIOD_END. */
    @PostMapping("/subscriptions/{id}/change-plan")
    SubscriptionView changePlan(@PathVariable UUID id, @RequestBody ChangePlan r) {
        return subscriptions.changePlan(id, resolve(r.planVersionId(), r.planCode(), r.planVersion()), r.timing());
    }

    @PostMapping("/subscriptions/{id}/migrate")
    SubscriptionView migrate(@PathVariable UUID id, @RequestBody Migrate r) {
        return subscriptions.migrate(id, r.version(), r.timing());
    }

    @PostMapping("/subscriptions/{id}/pause")
    SubscriptionView pause(@PathVariable UUID id) {
        return subscriptions.pause(id);
    }

    @PostMapping("/subscriptions/{id}/resume")
    SubscriptionView resume(@PathVariable UUID id) {
        return subscriptions.resume(id);
    }

    @PostMapping("/subscriptions/{id}/cancel")
    SubscriptionView cancel(@PathVariable UUID id, @RequestParam(defaultValue = "IMMEDIATE") ChangeTiming timing) {
        return subscriptions.cancel(id, timing);
    }

    private UUID resolve(UUID versionId, String planCode, Integer version) {
        if (versionId != null) return versionId;
        if (planCode == null) throw new IllegalArgumentException("planCode or planVersionId is required");
        return version == null ? catalogue.latest(planCode).id() : catalogue.version(planCode, version).id();
    }
}

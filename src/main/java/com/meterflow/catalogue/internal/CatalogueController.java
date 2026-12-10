package com.meterflow.catalogue.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.catalogue.PlanVersionView;
import com.meterflow.catalogue.TaxRuleView;
import com.meterflow.catalogue.pricing.PricingEngine;
import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class CatalogueController {

    private final PlanCatalogue catalogue;
    private final PricingEngine engine;

    CatalogueController(PlanCatalogue catalogue, PricingEngine engine) {
        this.catalogue = catalogue;
        this.engine = engine;
    }

    record CreatePlan(String code, String name, CurrencyCode currency, Integer trialDays, JsonNode definition) {
    }

    record EditPlan(CurrencyCode currency, Integer trialDays, JsonNode definition) {
    }

    record TaxRuleRequest(String code, String name, BigDecimal rate) {
    }

    @PostMapping("/plans")
    ResponseEntity<PlanVersionView> create(@RequestBody CreatePlan r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(catalogue.createPlan(r.code(), r.name(), r.currency(),
                r.trialDays() == null ? 0 : r.trialDays(), r.definition()));
    }

    /** Editing a plan never mutates it: it creates the next version. */
    @PutMapping("/plans/{code}")
    PlanVersionView edit(@PathVariable String code, @RequestBody EditPlan r) {
        return catalogue.newVersion(code, r.currency(), r.trialDays(), r.definition());
    }

    @GetMapping("/plans")
    List<PlanVersionView> plans() {
        return catalogue.latestVersions();
    }

    @GetMapping("/plan-versions")
    List<PlanVersionView> allVersions() {
        return catalogue.latestVersions().stream().flatMap(p -> catalogue.versions(p.planCode()).stream()).toList();
    }

    @GetMapping("/plan-versions/{id}")
    PlanVersionView versionById(@PathVariable java.util.UUID id) {
        return catalogue.version(id);
    }

    @GetMapping("/plans/{code}/versions")
    List<PlanVersionView> versions(@PathVariable String code) {
        return catalogue.versions(code);
    }

    @GetMapping("/plans/{code}/versions/{version}")
    PlanVersionView version(@PathVariable String code, @PathVariable int version) {
        return catalogue.version(code, version);
    }

    record PreviewRequest(CurrencyCode currency, JsonNode definition, java.util.Map<String, BigDecimal> usage, BigDecimal fixedFraction) {
    }

    /** Prices a plan definition against sample usage without saving it (plan designer preview). */
    @PostMapping("/plans/preview")
    com.meterflow.catalogue.pricing.ChargeResult preview(@RequestBody PreviewRequest r) {
        if (r.currency() == null || r.definition() == null) throw new IllegalArgumentException("currency and definition are required");
        var charge = engine.compile("preview", r.definition(), r.currency());
        var usage = r.usage() == null ? java.util.Map.<String, BigDecimal>of() : r.usage();
        BigDecimal fraction = r.fixedFraction() == null ? BigDecimal.ONE : r.fixedFraction();
        return charge.price(new com.meterflow.catalogue.pricing.PricingContext() {
            public CurrencyCode currency() {
                return r.currency();
            }

            public com.meterflow.catalogue.pricing.Usage usage(String metric) {
                BigDecimal q = usage.get(metric);
                return q == null ? com.meterflow.catalogue.pricing.Usage.NONE : new com.meterflow.catalogue.pricing.Usage(q, 0);
            }

            public BigDecimal fixedFraction() {
                return fraction;
            }
        });
    }

    @GetMapping("/charge-types")
    Set<String> chargeTypes() {
        return engine.chargeTypes();
    }

    @PostMapping("/tax-rules")
    TaxRuleView tax(@RequestBody TaxRuleRequest r) {
        return catalogue.defineTaxRule(r.code(), r.name(), r.rate());
    }

    @GetMapping("/tax-rules")
    List<TaxRuleView> taxRules() {
        return catalogue.taxRules();
    }
}

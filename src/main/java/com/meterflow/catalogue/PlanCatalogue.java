package com.meterflow.catalogue;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.catalogue.pricing.Charge;
import com.meterflow.shared.CurrencyCode;
import java.util.List;
import java.util.UUID;

/** Public API of the catalogue. */
public interface PlanCatalogue {

    PlanVersionView createPlan(String code, String name, CurrencyCode currency, int trialDays, JsonNode definition);

    /** Creates version n+1; existing subscriptions stay on their version until migrated. */
    PlanVersionView newVersion(String code, CurrencyCode currency, Integer trialDays, JsonNode definition);

    PlanVersionView version(UUID versionId);

    PlanVersionView version(String code, int version);

    PlanVersionView latest(String code);

    List<PlanVersionView> versions(String code);

    List<PlanVersionView> latestVersions();

    /** Compiled charge tree of a version (cached; versions are immutable). */
    Charge pricing(UUID versionId);

    TaxRuleView defineTaxRule(String code, String name, java.math.BigDecimal rate);

    java.util.Optional<TaxRuleView> taxRule(String code);

    List<TaxRuleView> taxRules();
}

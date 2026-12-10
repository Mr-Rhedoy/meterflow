package com.meterflow.catalogue.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.catalogue.PlanVersionView;
import com.meterflow.catalogue.TaxRuleView;
import com.meterflow.catalogue.pricing.Charge;
import com.meterflow.catalogue.pricing.PricingEngine;
import com.meterflow.metering.MetricService;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Json;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultPlanCatalogue implements PlanCatalogue {

    private final PlanRepository plans;
    private final PlanVersionRepository versions;
    private final TaxRuleRepository taxRules;
    private final PricingEngine engine;
    private final MetricService metrics;
    private final Clock clock;
    private final Map<UUID, Charge> compiled = new ConcurrentHashMap<>();
    private final Map<UUID, PlanVersionView> versionCache = new ConcurrentHashMap<>();

    DefaultPlanCatalogue(PlanRepository plans, PlanVersionRepository versions, TaxRuleRepository taxRules,
                         PricingEngine engine, MetricService metrics, Clock clock) {
        this.plans = plans;
        this.versions = versions;
        this.taxRules = taxRules;
        this.engine = engine;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Override
    @Transactional
    public PlanVersionView createPlan(String code, String name, CurrencyCode currency, int trialDays, JsonNode definition) {
        if (code == null || !code.matches("[a-zA-Z0-9_.-]{1,64}")) throw ApiException.badRequest("invalid plan code");
        if (plans.existsById(code)) throw ApiException.conflict("plan " + code + " already exists");
        var p = new PlanEntity();
        p.code = code;
        p.name = name == null ? code : name;
        p.createdAt = clock.instant();
        plans.save(p);
        return saveVersion(p, 1, currency, trialDays, definition);
    }

    @Override
    @Transactional
    public PlanVersionView newVersion(String code, CurrencyCode currency, Integer trialDays, JsonNode definition) {
        var p = plans.findById(code).orElseThrow(() -> ApiException.notFound("plan " + code));
        var last = versions.findFirstByPlanCodeOrderByVersionDesc(code).orElseThrow();
        return saveVersion(p, last.version + 1, currency == null ? last.currency : currency,
                trialDays == null ? last.trialDays : trialDays, definition == null ? Json.read(last.definition) : definition);
    }

    private PlanVersionView saveVersion(PlanEntity p, int n, CurrencyCode currency, int trialDays, JsonNode definition) {
        if (currency == null) throw ApiException.badRequest("currency is required (BDT or USD)");
        if (definition == null) throw ApiException.badRequest("definition is required");
        Charge charge;
        try {
            charge = engine.compile(p.name, definition, currency);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid plan definition: " + e.getMessage());
        }
        for (String m : PricingEngine.metricsOf(charge)) {
            if (!metrics.exists(m)) throw ApiException.badRequest("plan references unknown metric " + m);
        }
        var v = new PlanVersionEntity();
        v.id = UUID.randomUUID();
        v.planCode = p.code;
        v.version = n;
        v.currency = currency;
        v.trialDays = Math.max(0, trialDays);
        v.definition = Json.write(definition);
        v.createdAt = clock.instant();
        versions.save(v);
        return toView(v, p.name);
    }

    @Override
    @Transactional(readOnly = true)
    public PlanVersionView version(UUID id) {
        var cached = versionCache.get(id);
        if (cached != null) return cached;
        var v = versions.findById(id).orElseThrow(() -> ApiException.notFound("plan version " + id));
        var view = toView(v, planName(v.planCode));
        versionCache.put(id, view);
        return view;
    }

    @Override
    @Transactional(readOnly = true)
    public PlanVersionView version(String code, int version) {
        return versions.findByPlanCodeAndVersion(code, version).map(v -> toView(v, planName(code)))
                .orElseThrow(() -> ApiException.notFound("plan " + code + " v" + version));
    }

    @Override
    @Transactional(readOnly = true)
    public PlanVersionView latest(String code) {
        return versions.findFirstByPlanCodeOrderByVersionDesc(code).map(v -> toView(v, planName(code)))
                .orElseThrow(() -> ApiException.notFound("plan " + code));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlanVersionView> versions(String code) {
        String name = planName(code);
        return versions.findByPlanCodeOrderByVersionAsc(code).stream().map(v -> toView(v, name)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlanVersionView> latestVersions() {
        return plans.findAll().stream().sorted(Comparator.comparing(p -> p.code)).map(p -> latest(p.code)).toList();
    }

    @Override
    public Charge pricing(UUID versionId) {
        return compiled.computeIfAbsent(versionId, id -> {
            var v = version(id);
            return engine.compile(v.planName() + " v" + v.version(), v.definition(), v.currency());
        });
    }

    @Override
    @Transactional
    public TaxRuleView defineTaxRule(String code, String name, BigDecimal rate) {
        if (rate == null || rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
            throw ApiException.badRequest("rate must be between 0 and 1 (0.15 = 15%)");
        }
        var t = taxRules.findById(code).orElseGet(TaxRuleEntity::new);
        t.code = code;
        t.name = name;
        t.rate = rate;
        taxRules.save(t);
        return new TaxRuleView(t.code, t.name, t.rate);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TaxRuleView> taxRule(String code) {
        return code == null ? Optional.empty() : taxRules.findById(code).map(t -> new TaxRuleView(t.code, t.name, t.rate));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TaxRuleView> taxRules() {
        return taxRules.findAll().stream().map(t -> new TaxRuleView(t.code, t.name, t.rate)).toList();
    }

    private String planName(String code) {
        return plans.findById(code).map(p -> p.name).orElse(code);
    }

    private static PlanVersionView toView(PlanVersionEntity v, String name) {
        return new PlanVersionView(v.id, v.planCode, name, v.version, v.currency, v.trialDays, Json.read(v.definition),
                v.createdAt);
    }
}

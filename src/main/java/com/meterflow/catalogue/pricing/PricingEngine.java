package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Compiles a plan definition into a charge tree:
 * <pre>
 * {"charges":[{"type":"flat_fee","name":"Platform","amount":"2000"},
 *             {"type":"graduated","metric":"api_calls","freeUnits":10000,"tiers":[...]}],
 *  "minimumCommitment":"5000"}
 * </pre>
 */
@Component
public class PricingEngine {

    private final Map<String, ChargeFactory> factories;

    public PricingEngine(List<ChargeFactory> factories) {
        this.factories = factories.stream().collect(Collectors.toMap(ChargeFactory::type, Function.identity()));
    }

    public Set<String> chargeTypes() {
        return new TreeSet<>(factories.keySet());
    }

    public Charge compile(String planName, JsonNode definition, CurrencyCode currency) {
        JsonNode charges = definition.get("charges");
        if (charges == null || !charges.isArray() || charges.isEmpty()) {
            throw new IllegalArgumentException("plan definition needs a non-empty 'charges' array");
        }
        List<Charge> compiled = new ArrayList<>();
        for (JsonNode node : charges) compiled.add(compileCharge(new ChargeSpec(node), currency));
        CompositeCharge plan = new CompositeCharge(planName, compiled, definition);
        JsonNode min = definition.get("minimumCommitment");
        if (min != null && !min.isNull() && new BigDecimal(min.asText()).signum() > 0) {
            return new MinimumCommitment(plan, new BigDecimal(min.asText()));
        }
        return plan;
    }

    private Charge compileCharge(ChargeSpec spec, CurrencyCode currency) {
        if (spec.type() == null) throw new IllegalArgumentException("every charge needs a 'type'");
        ChargeFactory f = factories.get(spec.type());
        if (f == null) {
            throw new IllegalArgumentException("unknown charge type '" + spec.type() + "', known: " + chargeTypes());
        }
        Charge charge = f.create(spec, currency);
        BigDecimal free = spec.decimal("freeUnits", null);
        if (free != null && free.signum() > 0) {
            if (charge.kind() != ChargeKind.USAGE || charge.metric().isEmpty()) {
                throw new IllegalArgumentException("freeUnits only applies to usage charges");
            }
            charge = new FreeAllowance(charge, free);
        }
        return charge;
    }

    /** Metric codes referenced by a definition (used to validate plans and gather usage). */
    public static Set<String> metricsOf(Charge charge) {
        Set<String> out = new TreeSet<>();
        collect(charge, out);
        return out;
    }

    private static void collect(Charge c, Set<String> out) {
        if (c instanceof MinimumCommitment m) collect(m.plan(), out);
        else if (c instanceof CompositeCharge cc) cc.children().forEach(ch -> collect(ch, out));
        else c.metric().ifPresent(out::add);
    }
}

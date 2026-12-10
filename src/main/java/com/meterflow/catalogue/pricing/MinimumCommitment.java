package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.shared.Json;
import com.meterflow.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Decorator over a plan: if the plan's charges total less than the (prorated) minimum commitment,
 * a top-up line brings the total up to the minimum.
 */
public class MinimumCommitment implements Charge {

    private final CompositeCharge plan;
    private final BigDecimal minimum;

    public MinimumCommitment(CompositeCharge plan, BigDecimal minimum) {
        this.plan = plan;
        this.minimum = minimum;
    }

    public CompositeCharge plan() {
        return plan;
    }

    public BigDecimal minimum() {
        return minimum;
    }

    @Override
    public String name() {
        return plan.name();
    }

    @Override
    public String type() {
        return "minimum_commitment";
    }

    @Override
    public ChargeKind kind() {
        return ChargeKind.MINIMUM;
    }

    @Override
    public Optional<String> metric() {
        return Optional.empty();
    }

    @Override
    public JsonNode rule() {
        return plan.rule();
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        ChargeResult inner = plan.price(ctx);
        BigDecimal f = ctx.fixedFraction();
        Money floor = Money.of(minimum.multiply(f), ctx.currency());
        if (inner.amount().compareTo(floor) >= 0) return inner;
        Money topUp = floor.minus(inner.amount());
        List<ChargeResult> children = new ArrayList<>(inner.children());
        children.add(new ChargeResult("Minimum commitment top-up", type(), ChargeKind.MINIMUM, null, f, 0, topUp,
                List.of(new CalcStep("minimum " + minimum.toPlainString() + " x " + f.stripTrailingZeros().toPlainString()
                        + " - charges " + inner.amount().amount().toPlainString(), BigDecimal.ONE, topUp.amount(), topUp.amount())),
                Json.MAPPER.valueToTree(Map.of("type", "minimum_commitment", "minimum", minimum.toPlainString())), List.of()));
        return new ChargeResult(inner.name(), inner.type(), inner.kind(), null, BigDecimal.ZERO, 0, floor, List.of(),
                inner.rule(), children);
    }
}

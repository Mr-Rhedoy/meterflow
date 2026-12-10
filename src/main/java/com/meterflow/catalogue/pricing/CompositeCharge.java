package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Composite: a group of charges (a plan) priced as one; its amount is the sum of its children. */
public class CompositeCharge implements Charge {

    private final String name;
    private final List<Charge> children;
    private final JsonNode rule;

    public CompositeCharge(String name, List<Charge> children, JsonNode rule) {
        this.name = name;
        this.children = List.copyOf(children);
        this.rule = rule;
    }

    public List<Charge> children() {
        return children;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String type() {
        return "composite";
    }

    @Override
    public ChargeKind kind() {
        return ChargeKind.USAGE;
    }

    @Override
    public Optional<String> metric() {
        return Optional.empty();
    }

    @Override
    public JsonNode rule() {
        return rule;
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        List<ChargeResult> results = new ArrayList<>();
        Money total = Money.zero(ctx.currency());
        for (Charge c : children) {
            ChargeResult r = c.price(ctx);
            results.add(r);
            total = total.plus(r.amount());
        }
        return new ChargeResult(name, type(), kind(), null, BigDecimal.ZERO, 0, total, List.of(), rule, results);
    }
}

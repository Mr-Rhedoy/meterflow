package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Priced result of a charge (a leaf) or of a composite (with children). */
public record ChargeResult(String name, String type, ChargeKind kind, String metric, BigDecimal quantity,
                           long eventCount, Money amount, List<CalcStep> steps, JsonNode rule,
                           List<ChargeResult> children) {

    public ChargeResult {
        steps = steps == null ? List.of() : List.copyOf(steps);
        children = children == null ? List.of() : List.copyOf(children);
    }

    public boolean isLeaf() {
        return children.isEmpty();
    }

    /** Depth-first list of leaf results, which become invoice lines. */
    public List<ChargeResult> leaves() {
        if (isLeaf()) return List.of(this);
        List<ChargeResult> out = new ArrayList<>();
        for (var c : children) out.addAll(c.leaves());
        return out;
    }
}

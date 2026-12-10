package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Typed view over one charge's JSON configuration. */
public record ChargeSpec(JsonNode node) {

    public String type() {
        return text("type", null);
    }

    public String name() {
        return text("name", type() + (metric() == null ? "" : " - " + metric()));
    }

    public String metric() {
        return text("metric", null);
    }

    public String text(String field, String fallback) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? fallback : v.asText();
    }

    public BigDecimal decimal(String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) throw new IllegalArgumentException("charge '" + type() + "' needs '" + field + "'");
        return new BigDecimal(v.asText());
    }

    public BigDecimal decimal(String field, BigDecimal fallback) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? fallback : new BigDecimal(v.asText());
    }

    public String requireMetric() {
        if (metric() == null) throw new IllegalArgumentException("charge '" + type() + "' needs 'metric'");
        return metric();
    }

    public List<Tier> tiers() {
        JsonNode arr = node.get("tiers");
        if (arr == null || !arr.isArray() || arr.isEmpty()) {
            throw new IllegalArgumentException("charge '" + type() + "' needs non-empty 'tiers'");
        }
        List<Tier> tiers = new ArrayList<>();
        BigDecimal previous = BigDecimal.ZERO;
        for (int i = 0; i < arr.size(); i++) {
            JsonNode t = arr.get(i);
            JsonNode up = t.get("upTo");
            BigDecimal upTo = up == null || up.isNull() ? null : new BigDecimal(up.asText());
            if (upTo == null && i != arr.size() - 1) throw new IllegalArgumentException("only the last tier may be unbounded");
            if (upTo != null && upTo.compareTo(previous) <= 0) throw new IllegalArgumentException("tiers must ascend");
            if (i == arr.size() - 1 && upTo != null) throw new IllegalArgumentException("last tier must have upTo = null");
            tiers.add(new Tier(upTo, new BigDecimal(t.path("unitPrice").asText("0")),
                    new BigDecimal(t.path("flatFee").asText("0"))));
            if (upTo != null) previous = upTo;
        }
        return tiers;
    }

    public record Tier(BigDecimal upTo, BigDecimal unitPrice, BigDecimal flatFee) {
    }
}

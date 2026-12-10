package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Each unit is priced at the tier it falls in (like income tax brackets).
 * {"type":"graduated","metric":"api_calls","tiers":[{"upTo":10000,"unitPrice":"0"},{"upTo":null,"unitPrice":"0.02"}]}
 */
public class GraduatedTierCharge extends AbstractCharge {

    private final List<ChargeSpec.Tier> tiers;

    GraduatedTierCharge(ChargeSpec spec, CurrencyCode currency) {
        super(spec, currency);
        spec.requireMetric();
        this.tiers = spec.tiers();
    }

    @Override
    public ChargeKind kind() {
        return ChargeKind.USAGE;
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        Usage u = usage(ctx);
        BigDecimal q = u.quantity();
        BigDecimal lower = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        List<CalcStep> steps = new ArrayList<>();
        int n = 1;
        for (var tier : tiers) {
            if (q.compareTo(lower) <= 0) break;
            BigDecimal upper = tier.upTo() == null ? q : tier.upTo().min(q);
            BigDecimal units = upper.subtract(lower);
            BigDecimal amount = units.multiply(tier.unitPrice()).add(tier.flatFee());
            total = total.add(amount);
            steps.add(new CalcStep("tier " + n + " (" + lower.toPlainString() + " - "
                    + (tier.upTo() == null ? "inf" : tier.upTo().toPlainString()) + ")"
                    + (tier.flatFee().signum() > 0 ? " + flat " + tier.flatFee().toPlainString() : ""),
                    units, tier.unitPrice(), amount));
            if (tier.upTo() == null) break;
            lower = tier.upTo();
            n++;
        }
        return result(q, u.eventCount(), total, steps);
    }

    @Component
    static class Factory implements ChargeFactory {
        public String type() {
            return "graduated";
        }

        public Charge create(ChargeSpec spec, CurrencyCode currency) {
            return new GraduatedTierCharge(spec, currency);
        }
    }
}

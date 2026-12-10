package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Component;

/** All units are priced at the single tier the total quantity lands in. Same JSON shape as graduated. */
public class VolumeTierCharge extends AbstractCharge {

    private final List<ChargeSpec.Tier> tiers;

    VolumeTierCharge(ChargeSpec spec, CurrencyCode currency) {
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
        if (q.signum() == 0) return result(q, u.eventCount(), BigDecimal.ZERO, List.of());
        int n = 1;
        for (var tier : tiers) {
            if (tier.upTo() == null || q.compareTo(tier.upTo()) <= 0) {
                BigDecimal exact = q.multiply(tier.unitPrice()).add(tier.flatFee());
                return result(q, u.eventCount(), exact, List.of(new CalcStep(
                        "all units at tier " + n + (tier.flatFee().signum() > 0 ? " + flat " + tier.flatFee().toPlainString() : ""),
                        q, tier.unitPrice(), exact)));
            }
            n++;
        }
        throw new IllegalStateException("unreachable: last tier is unbounded");
    }

    @Component
    static class Factory implements ChargeFactory {
        public String type() {
            return "volume";
        }

        public Charge create(ChargeSpec spec, CurrencyCode currency) {
            return new VolumeTierCharge(spec, currency);
        }
    }
}

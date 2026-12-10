package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Component;

/** Fixed amount per period, prorated by the billable share of the period. {"type":"flat_fee","amount":"2000"} */
public class FlatFeeCharge extends AbstractCharge {

    private final BigDecimal amount;

    FlatFeeCharge(ChargeSpec spec, CurrencyCode currency) {
        super(spec, currency);
        this.amount = spec.decimal("amount");
    }

    @Override
    public ChargeKind kind() {
        return ChargeKind.FIXED;
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        BigDecimal f = ctx.fixedFraction();
        BigDecimal exact = amount.multiply(f);
        return result(f, 0, exact, List.of(new CalcStep(
                f.compareTo(BigDecimal.ONE) == 0 ? "flat fee" : "flat fee prorated x " + f.stripTrailingZeros().toPlainString(),
                f, amount, exact)));
    }

    @Component
    static class Factory implements ChargeFactory {
        public String type() {
            return "flat_fee";
        }

        public Charge create(ChargeSpec spec, CurrencyCode currency) {
            return new FlatFeeCharge(spec, currency);
        }
    }
}

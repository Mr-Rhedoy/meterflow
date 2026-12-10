package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Component;

/** quantity x unitPrice. {"type":"per_unit","metric":"sms_sent","unitPrice":"0.35"} */
public class PerUnitCharge extends AbstractCharge {

    private final BigDecimal unitPrice;

    PerUnitCharge(ChargeSpec spec, CurrencyCode currency) {
        super(spec, currency);
        spec.requireMetric();
        this.unitPrice = spec.decimal("unitPrice");
    }

    @Override
    public ChargeKind kind() {
        return ChargeKind.USAGE;
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        Usage u = usage(ctx);
        BigDecimal exact = u.quantity().multiply(unitPrice);
        return result(u.quantity(), u.eventCount(), exact,
                List.of(new CalcStep("units x unit price", u.quantity(), unitPrice, exact)));
    }

    @Component
    static class Factory implements ChargeFactory {
        public String type() {
            return "per_unit";
        }

        public Charge create(ChargeSpec spec, CurrencyCode currency) {
            return new PerUnitCharge(spec, currency);
        }
    }
}

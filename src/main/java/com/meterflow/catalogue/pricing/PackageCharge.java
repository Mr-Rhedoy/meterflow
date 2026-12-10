package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.stereotype.Component;

/** Price per started package. {"type":"package","metric":"sms_sent","packageSize":1000,"packagePrice":"250"} */
public class PackageCharge extends AbstractCharge {

    private final BigDecimal size;
    private final BigDecimal packagePrice;

    PackageCharge(ChargeSpec spec, CurrencyCode currency) {
        super(spec, currency);
        spec.requireMetric();
        this.size = spec.decimal("packageSize", new BigDecimal("1000"));
        this.packagePrice = spec.decimal("packagePrice");
        if (size.signum() <= 0) throw new IllegalArgumentException("packageSize must be > 0");
    }

    @Override
    public ChargeKind kind() {
        return ChargeKind.USAGE;
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        Usage u = usage(ctx);
        BigDecimal packages = u.quantity().divide(size, 0, RoundingMode.CEILING);
        BigDecimal exact = packages.multiply(packagePrice);
        return result(u.quantity(), u.eventCount(), exact, List.of(new CalcStep(
                "ceil(" + u.quantity().toPlainString() + " / " + size.toPlainString() + ") packages", packages,
                packagePrice, exact)));
    }

    @Component
    static class Factory implements ChargeFactory {
        public String type() {
            return "package";
        }

        public Charge create(ChargeSpec spec, CurrencyCode currency) {
            return new PackageCharge(spec, currency);
        }
    }
}

package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Seats x price per seat per period, prorated like a fixed fee. Seats come from a metric
 * (typically LATEST or MAX of "active_seats") or a fixed "seats" number.
 * {"type":"per_seat","metric":"active_seats","unitPrice":"500"}
 */
public class PerSeatCharge extends AbstractCharge {

    private final BigDecimal unitPrice;
    private final BigDecimal fixedSeats;

    PerSeatCharge(ChargeSpec spec, CurrencyCode currency) {
        super(spec, currency);
        this.unitPrice = spec.decimal("unitPrice");
        this.fixedSeats = spec.decimal("seats", null);
        if (spec.metric() == null && fixedSeats == null) throw new IllegalArgumentException("per_seat needs metric or seats");
    }

    @Override
    public ChargeKind kind() {
        return ChargeKind.FIXED;
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        Usage u = spec.metric() == null ? new Usage(fixedSeats, 0) : ctx.usage(spec.metric());
        BigDecimal f = ctx.fixedFraction();
        BigDecimal exact = u.quantity().multiply(unitPrice).multiply(f);
        String desc = "seats x price per seat" + (f.compareTo(BigDecimal.ONE) == 0 ? "" : " x " + f.stripTrailingZeros().toPlainString());
        return result(u.quantity(), u.eventCount(), exact, List.of(new CalcStep(desc, u.quantity(), unitPrice, exact)));
    }

    @Component
    static class Factory implements ChargeFactory {
        public String type() {
            return "per_seat";
        }

        public Charge create(ChargeSpec spec, CurrencyCode currency) {
            return new PerSeatCharge(spec, currency);
        }
    }
}

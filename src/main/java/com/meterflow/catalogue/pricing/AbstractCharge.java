package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Money;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/** Common state for leaf charges built from a {@link ChargeSpec}. */
public abstract class AbstractCharge implements Charge {

    protected final ChargeSpec spec;
    protected final CurrencyCode currency;

    protected AbstractCharge(ChargeSpec spec, CurrencyCode currency) {
        this.spec = spec;
        this.currency = currency;
    }

    @Override
    public String name() {
        return spec.name();
    }

    @Override
    public String type() {
        return spec.type();
    }

    @Override
    public Optional<String> metric() {
        return Optional.ofNullable(spec.metric());
    }

    @Override
    public JsonNode rule() {
        return spec.node();
    }

    protected Money money(BigDecimal exact) {
        return Money.of(exact, currency);
    }

    protected ChargeResult result(BigDecimal quantity, long events, BigDecimal exactAmount, List<CalcStep> steps) {
        return new ChargeResult(name(), type(), kind(), spec.metric(), quantity, events, money(exactAmount), steps,
                rule(), List.of());
    }

    protected Usage usage(PricingContext ctx) {
        return spec.metric() == null ? Usage.NONE : ctx.usage(spec.metric());
    }
}

package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Decorator: the first {@code freeUnits} of the metric are free; the wrapped charge prices the rest.
 * Applied to any usage charge whose JSON has "freeUnits".
 */
public class FreeAllowance implements Charge {

    private final Charge delegate;
    private final BigDecimal freeUnits;

    public FreeAllowance(Charge delegate, BigDecimal freeUnits) {
        this.delegate = delegate;
        this.freeUnits = freeUnits;
    }

    @Override
    public String name() {
        return delegate.name();
    }

    @Override
    public String type() {
        return delegate.type();
    }

    @Override
    public ChargeKind kind() {
        return delegate.kind();
    }

    @Override
    public Optional<String> metric() {
        return delegate.metric();
    }

    @Override
    public JsonNode rule() {
        return delegate.rule();
    }

    @Override
    public ChargeResult price(PricingContext ctx) {
        String metric = delegate.metric().orElseThrow();
        Usage actual = ctx.usage(metric);
        BigDecimal billable = actual.quantity().subtract(freeUnits).max(BigDecimal.ZERO);
        PricingContext reduced = new PricingContext() {
            public com.meterflow.shared.CurrencyCode currency() {
                return ctx.currency();
            }

            public Usage usage(String m) {
                return m.equals(metric) ? new Usage(billable, actual.eventCount()) : ctx.usage(m);
            }

            public BigDecimal fixedFraction() {
                return ctx.fixedFraction();
            }
        };
        ChargeResult inner = delegate.price(reduced);
        List<CalcStep> steps = new ArrayList<>();
        steps.add(new CalcStep("free allowance " + freeUnits.toPlainString() + " of "
                + actual.quantity().toPlainString() + " units", actual.quantity().min(freeUnits), BigDecimal.ZERO, BigDecimal.ZERO));
        steps.addAll(inner.steps());
        return new ChargeResult(inner.name(), inner.type(), inner.kind(), inner.metric(), actual.quantity(),
                actual.eventCount(), inner.amount(), steps, inner.rule(), List.of());
    }
}

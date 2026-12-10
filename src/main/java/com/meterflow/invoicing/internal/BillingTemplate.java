package com.meterflow.invoicing.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.catalogue.pricing.Charge;
import com.meterflow.catalogue.pricing.ChargeKind;
import com.meterflow.catalogue.pricing.ChargeResult;
import com.meterflow.catalogue.pricing.PricingContext;
import com.meterflow.catalogue.pricing.Usage;
import com.meterflow.invoicing.LineKind;
import com.meterflow.metering.UsageAggregate;
import com.meterflow.metering.UsageQuery;
import com.meterflow.metering.UsageScope;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Money;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.BillingSegment;
import com.meterflow.subscriptions.SubscriptionService;
import com.meterflow.subscriptions.SubscriptionView;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Template Method for computing an invoice. {@link #compute} fixes the order of the billing steps:
 * <ol>
 *   <li>{@link #prepare} - e.g. claim events for this invoice (hook)</li>
 *   <li>{@link #segments} - split the period by plan phases (overridable)</li>
 *   <li>price every segment with its plan's charge tree, reading usage through {@link #scope}</li>
 *   <li>{@link #adjustments} - late-event adjustments (hook)</li>
 * </ol>
 * The period-close run, the live estimate and the simulator are subclasses, so all three price
 * usage with exactly the same code (which is why the estimate matches the final invoice, QA5).
 */
public abstract class BillingTemplate {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneOffset.UTC);

    protected final PlanCatalogue catalogue;
    protected final UsageQuery usage;
    protected final SubscriptionService subscriptions;

    protected BillingTemplate(PlanCatalogue catalogue, UsageQuery usage, SubscriptionService subscriptions) {
        this.catalogue = catalogue;
        this.usage = usage;
        this.subscriptions = subscriptions;
    }

    public record Request(SubscriptionView subscription, Period period, UUID invoiceId, UUID planOverride, Instant now) {
    }

    public record Computed(List<DraftLine> lines, UUID planVersionId, Money subtotal) {
    }

    /** The template method. */
    public final Computed compute(Request req) {
        prepare(req);
        List<BillingSegment> segments = segments(req);
        boolean multi = segments.size() > 1;
        List<DraftLine> lines = new ArrayList<>();
        UUID lastPlan = req.planOverride() != null ? req.planOverride() : req.subscription().planVersionId();
        for (BillingSegment seg : segments) {
            lines.addAll(priceSegment(req, seg, multi));
            lastPlan = seg.planVersionId();
        }
        lines.addAll(adjustments(req));
        CurrencyCode cur = req.subscription().currency();
        Money subtotal = lines.stream().map(DraftLine::amount).reduce(Money.zero(cur), Money::plus);
        return new Computed(lines, lastPlan, subtotal);
    }

    // ------------------------------------------------------------------ steps

    protected void prepare(Request req) {
    }

    protected List<BillingSegment> segments(Request req) {
        return subscriptions.segments(req.subscription().id(), req.period());
    }

    /** Which events a segment's usage is read from. */
    protected abstract UsageScope scope(Request req, Period segment);

    protected List<DraftLine> adjustments(Request req) {
        return List.of();
    }

    // ------------------------------------------------------------------ shared machinery

    protected List<DraftLine> priceSegment(Request req, BillingSegment seg, boolean multi) {
        Charge plan = catalogue.pricing(seg.planVersionId());
        ChargeResult result = plan.price(context(req.subscription().currency(), seg.fixedFraction(),
                m -> usage.aggregate(m, scope(req, seg.period()))));
        String suffix = multi ? " (" + planLabel(seg.planVersionId()) + ", " + range(seg.period()) + ")" : "";
        List<DraftLine> out = new ArrayList<>();
        for (ChargeResult leaf : result.leaves()) {
            out.add(new DraftLine(kindOf(leaf.kind()), leaf.name() + suffix, leaf.type(), leaf.metric(),
                    leaf.quantity(), leaf.metric() == null ? null : leaf.eventCount(), leaf.amount(),
                    seg.period().start(), seg.period().end(), leaf.rule(), calculation(leaf, seg)));
        }
        return out;
    }

    protected static PricingContext context(CurrencyCode currency, BigDecimal fraction,
                                            Function<String, UsageAggregate> lookup) {
        Map<String, Usage> cache = new HashMap<>();
        return new PricingContext() {
            public CurrencyCode currency() {
                return currency;
            }

            public Usage usage(String metric) {
                return cache.computeIfAbsent(metric, m -> {
                    UsageAggregate a = lookup.apply(m);
                    return new Usage(a.quantity(), a.eventCount());
                });
            }

            public BigDecimal fixedFraction() {
                return fraction;
            }
        };
    }

    protected static LineKind kindOf(ChargeKind k) {
        return switch (k) {
            case FIXED -> LineKind.FIXED;
            case USAGE -> LineKind.USAGE;
            case MINIMUM -> LineKind.MINIMUM;
        };
    }

    protected Map<String, Object> calculation(ChargeResult leaf, BillingSegment seg) {
        Map<String, Object> calc = new LinkedHashMap<>();
        calc.put("planVersionId", seg.planVersionId());
        calc.put("segment", Map.of("from", seg.period().start(), "to", seg.period().end()));
        calc.put("fixedFraction", seg.fixedFraction().stripTrailingZeros().toPlainString());
        calc.put("steps", leaf.steps());
        calc.put("amount", leaf.amount().amount());
        return calc;
    }

    /**
     * Adjustment lines for an earlier period: re-prices it with {@code full} usage and with the usage
     * it was billed on ({@code before}) and emits one line per charge whose amount changed. Charges are
     * matched by name and type, so usage, per-seat and minimum-commitment top-ups are all re-evaluated.
     */
    protected List<DraftLine> adjustmentLines(Request req, Period p, Function<Period, UsageScope> full,
                                              Function<Period, UsageScope> before, Function<Period, UsageScope> late) {
        List<DraftLine> out = new ArrayList<>();
        var cur = req.subscription().currency();
        for (BillingSegment seg : subscriptions.segments(req.subscription().id(), p)) {
            Charge plan = catalogue.pricing(seg.planVersionId());
            ChargeResult f = plan.price(context(cur, seg.fixedFraction(), m -> usage.aggregate(m, full.apply(seg.period()))));
            ChargeResult b = plan.price(context(cur, seg.fixedFraction(), m -> usage.aggregate(m, before.apply(seg.period()))));
            Map<String, ChargeResult> fullLeaves = keyed(f), beforeLeaves = keyed(b);
            var keys = new java.util.LinkedHashSet<String>(fullLeaves.keySet());
            keys.addAll(beforeLeaves.keySet());
            for (String key : keys) {
                ChargeResult fl = fullLeaves.get(key), bl = beforeLeaves.get(key);
                ChargeResult ref = fl != null ? fl : bl;
                Money fa = fl == null ? Money.zero(cur) : fl.amount();
                Money ba = bl == null ? Money.zero(cur) : bl.amount();
                long lateEvents = ref.metric() == null ? 0 : usage.aggregate(ref.metric(), late.apply(seg.period())).eventCount();
                Money delta = fa.minus(ba);
                if (delta.isZero() && lateEvents == 0) continue;
                BigDecimal fq = fl == null ? BigDecimal.ZERO : fl.quantity();
                BigDecimal bq = bl == null ? BigDecimal.ZERO : bl.quantity();
                Map<String, Object> calc = new LinkedHashMap<>();
                calc.put("adjustedPeriod", Map.of("from", p.start(), "to", p.end()));
                calc.put("planVersionId", seg.planVersionId());
                calc.put("lateEvents", lateEvents);
                calc.put("recomputed", Map.of("quantity", fq, "amount", fa.amount(), "steps", fl == null ? List.of() : fl.steps()));
                calc.put("previouslyBilled", Map.of("quantity", bq, "amount", ba.amount(), "steps", bl == null ? List.of() : bl.steps()));
                calc.put("amount", delta.amount());
                out.add(new DraftLine(LineKind.ADJUSTMENT, "Late usage adjustment: " + ref.name() + " (" + range(p) + ")",
                        ref.type(), ref.metric(), fq.subtract(bq), ref.metric() == null ? null : lateEvents, delta,
                        seg.period().start(), seg.period().end(), ref.rule(), calc));
            }
        }
        return out;
    }

    private static Map<String, ChargeResult> keyed(ChargeResult root) {
        Map<String, ChargeResult> out = new LinkedHashMap<>();
        for (ChargeResult leaf : root.leaves()) {
            String base = leaf.name() + "|" + leaf.type() + "|" + leaf.metric();
            String key = base;
            for (int i = 2; out.containsKey(key); i++) key = base + "#" + i;
            out.put(key, leaf);
        }
        return out;
    }

    protected String planLabel(UUID versionId) {
        var v = catalogue.version(versionId);
        return v.planCode() + " v" + v.version();
    }

    protected static String range(Period p) {
        return DAY.format(p.start()) + " - " + DAY.format(p.end());
    }
}

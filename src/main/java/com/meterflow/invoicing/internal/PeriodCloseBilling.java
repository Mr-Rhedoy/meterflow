package com.meterflow.invoicing.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.catalogue.pricing.Charge;
import com.meterflow.catalogue.pricing.ChargeResult;
import com.meterflow.invoicing.LineKind;
import com.meterflow.metering.EventClaims;
import com.meterflow.metering.UsageQuery;
import com.meterflow.metering.UsageScope;
import com.meterflow.shared.Money;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.BillingSegment;
import com.meterflow.subscriptions.SubscriptionService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Billing at period close. Claims the customer's unbilled events for this invoice, prices the
 * period, and turns late events of earlier periods into adjustment lines:
 * adjustment = price(all charged events of that period) - price(events charged before).
 */
@Component
public class PeriodCloseBilling extends BillingTemplate {

    private final EventClaims claims;
    private final InvoiceRepository invoices;
    private final Duration lateGrace;
    private final ThreadLocal<List<Period>> adjustmentPeriods = ThreadLocal.withInitial(List::of);

    PeriodCloseBilling(PlanCatalogue catalogue, UsageQuery usage, SubscriptionService subscriptions, EventClaims claims,
                       InvoiceRepository invoices, @Value("${meterflow.billing.late-event-grace:PT72H}") Duration lateGrace) {
        super(catalogue, usage, subscriptions);
        this.claims = claims;
        this.invoices = invoices;
        this.lateGrace = lateGrace;
    }

    @Override
    protected void prepare(Request req) {
        var sub = req.subscription();
        var claim = claims.claimUnbilled(sub.customerId(), req.period().end(), req.invoiceId());
        List<Period> earlier = new ArrayList<>();
        if (claim.earliestOccurredAt() != null && claim.earliestOccurredAt().isBefore(req.period().start())) {
            for (Invoice prior : invoices.findPriorPeriods(sub.id(), claim.earliestOccurredAt(), req.period().start())) {
                earlier.add(new Period(prior.periodStart, prior.periodEnd));
            }
        }
        claims.classify(req.invoiceId(), req.period(), earlier, lateGrace);
        adjustmentPeriods.set(earlier);
    }

    @Override
    protected UsageScope scope(Request req, Period segment) {
        return UsageScope.onInvoice(req.subscription().customerId(), segment.start(), segment.end(), req.invoiceId());
    }

    @Override
    protected List<DraftLine> adjustments(Request req) {
        List<DraftLine> out = new ArrayList<>();
        try {
            String c = req.subscription().customerId();
            for (Period p : adjustmentPeriods.get()) {
                out.addAll(adjustmentLines(req, p,
                        seg -> UsageScope.charged(c, seg.start(), seg.end()),
                        seg -> UsageScope.chargedBefore(c, seg.start(), seg.end(), req.invoiceId()),
                        seg -> scope(req, seg)));
            }
            return out;
        } finally {
            adjustmentPeriods.remove();
        }
    }
}

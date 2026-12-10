package com.meterflow.invoicing.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.metering.UsageQuery;
import com.meterflow.metering.UsageScope;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.SubscriptionService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Live estimate of the current period: same pricing, reading every event received so far, plus the
 * adjustments that late events of the previous period (received within the grace window) will add.
 */
@Component
public class EstimateBilling extends BillingTemplate {

    private final InvoiceRepository invoices;
    private final Duration lateGrace;

    EstimateBilling(PlanCatalogue catalogue, UsageQuery usage, SubscriptionService subscriptions,
                    InvoiceRepository invoices, @Value("${meterflow.billing.late-event-grace:PT72H}") Duration lateGrace) {
        super(catalogue, usage, subscriptions);
        this.invoices = invoices;
        this.lateGrace = lateGrace;
    }

    @Override
    protected UsageScope scope(Request req, Period segment) {
        return UsageScope.all(req.subscription().customerId(), segment.start(), segment.end());
    }

    @Override
    protected List<DraftLine> adjustments(Request req) {
        List<DraftLine> out = new ArrayList<>();
        String c = req.subscription().customerId();
        java.time.Instant from = req.period().start().minus(Duration.ofDays(40));
        for (Invoice prior : invoices.findPriorPeriods(req.subscription().id(), from, req.period().start())) {
            Period p = new Period(prior.periodStart, prior.periodEnd);
            java.time.Instant cutoff = p.end().plus(lateGrace);
            out.addAll(adjustmentLines(req, p,
                    seg -> UsageScope.chargedOrPending(c, seg.start(), seg.end(), cutoff),
                    seg -> UsageScope.charged(c, seg.start(), seg.end()),
                    seg -> UsageScope.pendingLate(c, seg.start(), seg.end(), cutoff)));
        }
        return out;
    }
}

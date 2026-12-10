package com.meterflow.invoicing.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.metering.UsageQuery;
import com.meterflow.metering.UsageScope;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.BillingSegment;
import com.meterflow.subscriptions.SubscriptionService;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Component;

/** Simulator (FR10): re-prices a past period's charged events under any plan version, as one full segment. */
@Component
public class SimulationBilling extends BillingTemplate {

    SimulationBilling(PlanCatalogue catalogue, UsageQuery usage, SubscriptionService subscriptions) {
        super(catalogue, usage, subscriptions);
    }

    @Override
    protected List<BillingSegment> segments(Request req) {
        return List.of(new BillingSegment(req.period(), req.planOverride(), BigDecimal.ONE));
    }

    @Override
    protected UsageScope scope(Request req, Period segment) {
        return req.invoiceId() == null
                ? UsageScope.all(req.subscription().customerId(), segment.start(), segment.end())
                : UsageScope.charged(req.subscription().customerId(), segment.start(), segment.end());
    }
}

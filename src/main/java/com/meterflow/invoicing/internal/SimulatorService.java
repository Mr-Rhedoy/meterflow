package com.meterflow.invoicing.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.invoicing.InvoiceStatus;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.Money;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.SubscriptionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** FR10 simulator: what would last month's invoice have been under another plan version? */
@Service
public class SimulatorService {

    private final InvoiceRepository invoices;
    private final SubscriptionService subscriptions;
    private final CustomerService customers;
    private final PlanCatalogue catalogue;
    private final SimulationBilling simulation;

    SimulatorService(InvoiceRepository invoices, SubscriptionService subscriptions, CustomerService customers,
                     PlanCatalogue catalogue, SimulationBilling simulation) {
        this.invoices = invoices;
        this.subscriptions = subscriptions;
        this.customers = customers;
        this.catalogue = catalogue;
        this.simulation = simulation;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> simulate(String customerId, String planCode, Integer version, Instant from, Instant to) {
        var plan = version == null ? catalogue.latest(planCode) : catalogue.version(planCode, version);
        Invoice actual = invoices.findFirstByCustomerIdAndStatusInOrderByPeriodStartDesc(customerId,
                List.of(InvoiceStatus.FINALISED, InvoiceStatus.PAID)).orElse(null);
        Period period;
        UUID subscriptionId;
        if (from != null && to != null) {
            period = new Period(from, to);
            subscriptionId = subscriptions.current(customerId).map(s -> s.id())
                    .or(() -> actual == null ? java.util.Optional.empty() : java.util.Optional.of(actual.subscriptionId))
                    .orElseThrow(() -> ApiException.notFound("subscription for " + customerId));
        } else {
            if (actual == null) throw ApiException.notFound("finalised invoice for " + customerId + " (or pass from/to)");
            period = new Period(actual.periodStart, actual.periodEnd);
            subscriptionId = actual.subscriptionId;
        }
        var sub = subscriptions.get(subscriptionId);
        if (sub.currency() != plan.currency()) {
            throw ApiException.badRequest("plan is priced in " + plan.currency() + " but the subscription bills in " + sub.currency());
        }
        boolean useBilledEvents = actual != null && actual.periodStart.equals(period.start());
        var computed = simulation.compute(new BillingTemplate.Request(sub, period,
                useBilledEvents ? actual.id : null, plan.id(), Instant.now()));
        BigDecimal rate = catalogue.taxRule(customers.get(customerId).taxRuleCode()).map(t -> t.rate()).orElse(BigDecimal.ZERO);
        Money tax = Money.zero(sub.currency());
        for (DraftLine l : computed.lines()) tax = tax.plus(l.amount().times(rate));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customerId", customerId);
        out.put("period", Map.of("from", period.start(), "to", period.end()));
        out.put("plan", Map.of("code", plan.planCode(), "version", plan.version(), "id", plan.id()));
        out.put("lines", computed.lines().stream().map(l -> Map.of("description", l.description(), "kind", l.kind(),
                "quantity", l.quantity() == null ? BigDecimal.ZERO : l.quantity().stripTrailingZeros(),
                "amount", l.amount().amount(), "calculation", l.calculation())).toList());
        out.put("subtotal", computed.subtotal().amount());
        out.put("tax", tax.amount());
        out.put("total", computed.subtotal().plus(tax).amount());
        if (useBilledEvents) {
            out.put("actualInvoice", Map.of("id", actual.id, "number", actual.number, "planVersionId", actual.planVersionId,
                    "total", actual.total, "difference", computed.subtotal().plus(tax).amount().subtract(actual.total)));
        }
        return out;
    }
}

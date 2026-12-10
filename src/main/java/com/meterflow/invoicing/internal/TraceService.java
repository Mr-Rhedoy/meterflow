package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.InvoiceView;
import com.meterflow.invoicing.LineKind;
import com.meterflow.metering.MetricService;
import com.meterflow.metering.UsageQuery;
import com.meterflow.metering.UsageScope;
import com.meterflow.shared.ApiException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * QA5 transparency: one call explains an invoice line - the metric definition, the events behind it
 * (re-counted live from the event log and compared with what was billed), the price rule and every
 * calculation step, and the tax rule.
 */
@Service
public class TraceService {

    private final BillingService billing;
    private final UsageQuery usage;
    private final MetricService metrics;

    TraceService(BillingService billing, UsageQuery usage, MetricService metrics) {
        this.billing = billing;
        this.usage = usage;
        this.metrics = metrics;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> trace(UUID invoiceId, UUID lineId) {
        InvoiceView inv = billing.get(invoiceId);
        InvoiceView.Line line = inv.lines().stream().filter(l -> l.id().equals(lineId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("line " + lineId + " on invoice " + invoiceId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoice", Map.of("id", inv.id(), "number", inv.number() == null ? "(draft)" : inv.number(),
                "customerId", inv.customerId(), "period", Map.of("from", inv.periodStart(), "to", inv.periodEnd()),
                "currency", inv.currency(), "status", inv.status()));
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", line.id());
        l.put("description", line.description());
        l.put("kind", line.kind());
        l.put("chargeType", line.chargeType());
        l.put("quantity", line.quantity());
        l.put("eventCount", line.eventCount());
        l.put("amount", line.amount());
        l.put("taxAmount", line.taxAmount());
        l.put("taxRule", line.taxRule());
        out.put("line", l);
        out.put("priceRule", line.priceRule());
        out.put("calculation", line.calculation());
        if (line.metricCode() != null && line.usageFrom() != null && line.kind() != LineKind.INFO) {
            var metric = metrics.get(line.metricCode());
            out.put("metric", metric);
            var scope = UsageScope.onInvoice(inv.customerId(), line.usageFrom(), line.usageTo(), inv.id());
            var recount = usage.aggregate(line.metricCode(), scope);
            Map<String, Object> verify = new LinkedHashMap<>();
            verify.put("usageWindow", Map.of("from", line.usageFrom(), "to", line.usageTo()));
            verify.put("eventsOnInvoiceNow", recount.eventCount());
            verify.put("billedEventCount", line.eventCount());
            if (line.kind() == LineKind.USAGE || line.kind() == LineKind.FIXED) {
                verify.put("aggregatedQuantityNow", recount.quantity());
                verify.put("matches", line.eventCount() != null && line.eventCount() == recount.eventCount()
                        && line.quantity() != null && line.quantity().compareTo(recount.quantity()) == 0);
            } else {
                verify.put("matches", line.eventCount() != null && line.eventCount() == recount.eventCount());
            }
            out.put("verification", verify);
            out.put("sampleEvents", usage.sample(line.metricCode(), scope, 10));
        }
        out.put("invoiceEventStatus", usage.statusCounts(inv.id()));
        return out;
    }
}

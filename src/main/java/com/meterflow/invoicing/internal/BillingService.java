package com.meterflow.invoicing.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.catalogue.TaxRuleView;
import com.meterflow.invoicing.InvoiceApi;
import com.meterflow.invoicing.InvoiceFinalised;
import com.meterflow.invoicing.InvoiceStatus;
import com.meterflow.invoicing.InvoiceView;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.Json;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.SubscriptionService;
import com.meterflow.subscriptions.SubscriptionView;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates draft invoices for due periods and finalises them. Creating the invoice, claiming its
 * events and advancing the subscription happen in one transaction, guarded by the unique
 * (subscription, period_start) constraint: a crashed run either committed all three or none.
 */
@Service
public class BillingService implements InvoiceApi {

    private static final int MAX_CATCH_UP_PERIODS = 24;

    private final SubscriptionService subscriptions;
    private final CustomerService customers;
    private final PlanCatalogue catalogue;
    private final PeriodCloseBilling periodClose;
    private final InvoiceRepository invoices;
    private final InvoiceLineRepository lines;
    private final CreditService credits;
    private final ApplicationEventPublisher events;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    BillingService(SubscriptionService subscriptions, CustomerService customers, PlanCatalogue catalogue,
                   PeriodCloseBilling periodClose, InvoiceRepository invoices, InvoiceLineRepository lines,
                   CreditService credits, ApplicationEventPublisher events, JdbcTemplate jdbc, Clock clock) {
        this.subscriptions = subscriptions;
        this.customers = customers;
        this.catalogue = catalogue;
        this.periodClose = periodClose;
        this.invoices = invoices;
        this.lines = lines;
        this.credits = credits;
        this.events = events;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Bills every period of the subscription that ended at or before {@code runAt}. Returns drafts created. */
    @Transactional
    public List<UUID> billDue(UUID subscriptionId, Instant runAt) {
        var created = new java.util.ArrayList<UUID>();
        for (int i = 0; i < MAX_CATCH_UP_PERIODS; i++) {
            SubscriptionView sub = subscriptions.get(subscriptionId);
            if (!sub.billingActive() || sub.currentPeriodEnd().isAfter(runAt)) break;
            Period period = new Period(sub.currentPeriodStart(), sub.currentPeriodEnd());
            if (invoices.existsBySubscriptionIdAndPeriodStart(sub.id(), period.start())) {
                subscriptions.advancePeriod(sub.id(), period.start()); // defensive: never invoice twice
                continue;
            }
            created.add(createDraft(sub, period));
            subscriptions.advancePeriod(sub.id(), period.start());
        }
        return created;
    }

    private UUID createDraft(SubscriptionView sub, Period period) {
        UUID invoiceId = UUID.randomUUID();
        var computed = periodClose.compute(new BillingTemplate.Request(sub, period, invoiceId, null, clock.instant()));
        var customer = customers.get(sub.customerId());
        TaxRuleView tax = catalogue.taxRule(customer.taxRuleCode()).orElse(null);
        var b = Invoice.builder().id(invoiceId)
                .customer(sub.customerId(), sub.id())
                .planVersion(computed.planVersionId())
                .period(period.start(), period.end())
                .currency(sub.currency())
                .createdAt(clock.instant());
        if (tax != null) b.taxRule(tax.code(), tax.name(), tax.rate());
        for (DraftLine l : computed.lines()) {
            b.line(l.kind(), l.description(), l.chargeType(), l.metricCode(), l.quantity(), l.eventCount(), l.amount(),
                    l.usageFrom(), l.usageTo(), l.priceRule(), l.calculation());
        }
        Invoice inv = b.build();
        invoices.save(inv);
        lines.saveAll(inv.pendingLines);
        return inv.id;
    }

    @Override
    @Transactional
    public InvoiceView finalise(UUID invoiceId) {
        Invoice inv = load(invoiceId);
        if (inv.status != InvoiceStatus.DRAFT) return view(inv); // idempotent
        credits.applyTo(inv);
        Long seq = jdbc.queryForObject("select nextval('invoice_number_seq')", Long.class);
        inv.number = "MF-" + inv.periodEnd.atZone(ZoneOffset.UTC).getYear() + "-" + String.format("%06d", seq);
        inv.status = InvoiceStatus.FINALISED;
        inv.finalisedAt = clock.instant();
        if (inv.amountDue.signum() == 0) {
            inv.status = InvoiceStatus.PAID;
            inv.paidAt = inv.finalisedAt;
        }
        invoices.save(inv);
        events.publishEvent(new InvoiceFinalised(inv.id, inv.number, inv.customerId, inv.currency, inv.total,
                inv.amountDue, inv.periodStart, inv.periodEnd, inv.finalisedAt));
        return view(inv);
    }

    @Override
    @Transactional
    public InvoiceView markPaid(UUID invoiceId, Instant at) {
        Invoice inv = load(invoiceId);
        if (inv.status == InvoiceStatus.FINALISED) {
            inv.status = InvoiceStatus.PAID;
            inv.paidAt = at;
            invoices.save(inv);
        }
        return view(inv);
    }

    @Override
    @Transactional(readOnly = true)
    public InvoiceView get(UUID invoiceId) {
        return view(load(invoiceId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<InvoiceView> forCustomer(String customerId) {
        return invoices.findByCustomerIdOrderByPeriodStartDesc(customerId).stream().map(this::view).toList();
    }

    /** Invoice headers (no lines) for lists, newest first. */
    @Transactional(readOnly = true)
    public List<InvoiceView> list(String customerId, InvoiceStatus status) {
        var all = customerId == null
                ? invoices.findAll(org.springframework.data.domain.Sort.by("createdAt").descending())
                : invoices.findByCustomerIdOrderByPeriodStartDesc(customerId);
        return all.stream().filter(i -> status == null || i.status == status).limit(500)
                .map(i -> header(i)).toList();
    }

    private InvoiceView header(Invoice i) {
        return new InvoiceView(i.id, i.number, i.customerId, i.subscriptionId, i.planVersionId, i.periodStart,
                i.periodEnd, i.currency, i.status, i.taxRuleCode, i.taxRuleName, i.taxRate, i.subtotal, i.taxTotal,
                i.total, i.creditsApplied, i.creditNotesTotal, i.amountDue, i.createdAt, i.finalisedAt, i.paidAt, List.of());
    }

    Invoice load(UUID id) {
        return invoices.findById(id).orElseThrow(() -> ApiException.notFound("invoice " + id));
    }

    List<InvoiceLine> linesOf(UUID invoiceId) {
        return lines.findByInvoiceIdOrderByPositionAsc(invoiceId);
    }

    InvoiceView view(Invoice i) {
        String taxLabel = i.taxRuleCode == null ? "no tax rule"
                : i.taxRuleName + " " + i.taxRate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
        var ls = linesOf(i.id).stream().map(l -> new InvoiceView.Line(l.id, l.position, l.kind, l.description,
                l.chargeType, l.metricCode, l.quantity == null ? null : l.quantity.stripTrailingZeros(), l.eventCount,
                l.amount, l.taxAmount, taxLabel, l.usageFrom, l.usageTo, json(l.priceRule), json(l.calculation))).toList();
        return new InvoiceView(i.id, i.number, i.customerId, i.subscriptionId, i.planVersionId, i.periodStart,
                i.periodEnd, i.currency, i.status, i.taxRuleCode, i.taxRuleName, i.taxRate, i.subtotal, i.taxTotal,
                i.total, i.creditsApplied, i.creditNotesTotal, i.amountDue, i.createdAt, i.finalisedAt, i.paidAt, ls);
    }

    private static JsonNode json(String s) {
        return s == null ? null : Json.read(s);
    }
}

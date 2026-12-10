package com.meterflow.invoicing;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.invoicing.internal.BudgetService;
import com.meterflow.invoicing.internal.LiveSpendService;
import com.meterflow.notifications.internal.NotificationService;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LiveSpendIT extends IntegrationTest {

    @Autowired LiveSpendService liveSpend;
    @Autowired BudgetService budgets;
    @Autowired NotificationService notifications;

    @BeforeEach
    void setUp() {
        standardMetrics();
        var p = plan("p", CurrencyCode.BDT, 0, """
                {"charges":[
                  {"type":"flat_fee","name":"Platform fee","amount":"500"},
                  {"type":"graduated","name":"API calls","metric":"api_calls","freeUnits":1000,
                   "tiers":[{"upTo":20000,"unitPrice":"0.05"},{"upTo":null,"unitPrice":"0.02"}]},
                  {"type":"package","name":"SMS","metric":"sms","packageSize":100,"packagePrice":"30"}]}""");
        customerOn("c1", p, day(3, 1), "VAT15");
    }

    @Test
    void estimateMatchesTheFinalInvoiceForTheSameEvents() {
        clock.set(day(3, 28));
        Random rnd = new Random(7);
        List<com.meterflow.metering.UsageEventInput> events = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            events.add(event("c1", rnd.nextInt(4) == 0 ? "sms" : "api_calls", String.valueOf(1 + rnd.nextInt(20)),
                    day(3, 1).plusSeconds(rnd.nextInt(26 * 86400))));
        }
        ingest(events);
        worker.processBatch();
        awaitEvents();
        var estimate = liveSpend.estimate("c1");

        runBilling(day(4, 1));
        var invoice = invoicesOf("c1").get(0);
        BigDecimal diff = estimate.estimatedTotal().subtract(invoice.total()).abs();
        assertThat(diff.divide(invoice.total(), MathContext.DECIMAL64)).isLessThanOrEqualTo(new BigDecimal("0.01"));
        assertThat(estimate.estimatedTotal()).isEqualByComparingTo(invoice.total()); // in fact identical
        assertThat(estimate.estimatedTax()).isEqualByComparingTo(invoice.taxTotal());
    }

    @Test
    void estimateIncludesLateEventsThatWillBeBilledAsAdjustments() {
        clock.set(day(3, 20));
        runBilling(day(4, 1));                                              // March billed with no usage
        clock.set(day(4, 2));
        ingest(List.of(event("c1", "api_calls", "2000", day(3, 30))));     // late March usage
        worker.processBatch();
        awaitEvents();
        var estimate = liveSpend.estimate("c1");
        var adj = estimate.lines().stream().filter(l -> "ADJUSTMENT".equals(l.kind())).toList();
        assertThat(adj).hasSize(1);
        assertThat(adj.get(0).amount()).isEqualByComparingTo("50.00");     // (2000 - 1000 free) x 0.05

        runBilling(day(5, 1));                                              // and the invoice agrees
        var april = invoicesOf("c1").get(1);
        assertThat(april.lines().stream().filter(l -> l.kind() == LineKind.ADJUSTMENT)
                .map(InvoiceView.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("50.00");
    }

    @Test
    void estimateIsCachedAndRefreshedWhenTheQueueWorkerSeesNewUsage() {
        clock.set(day(3, 10));
        ingest(List.of(event("c1", "api_calls", "5000", day(3, 5))));
        worker.processBatch();
        awaitEvents();
        var first = liveSpend.estimate("c1");
        ingest(List.of(event("c1", "api_calls", "5000", day(3, 6))));
        assertThat(liveSpend.estimate("c1").subtotal()).isEqualByComparingTo(first.subtotal()); // cached
        worker.processBatch();
        awaitEvents();
        assertThat(liveSpend.estimate("c1").subtotal()).isGreaterThan(first.subtotal());        // refreshed
    }

    @Test
    void budgetAlertsFireOnceAt50_80And100Percent() {
        clock.set(day(3, 10));
        budgets.setBudget("c1", new BigDecimal("2000"));   // platform fee alone: 575 incl. VAT = 28.75%
        assertThat(liveSpend.estimate("c1").alertsFired()).isEmpty();

        ingest(List.of(event("c1", "api_calls", "11000", day(3, 5))));  // +500 +75 VAT -> 1150 = 57.5%
        worker.processBatch();
        awaitEvents();
        assertThat(liveSpend.estimate("c1").alertsFired()).containsExactly(50);

        ingest(List.of(event("c1", "api_calls", "6000", day(3, 6))));   // +300 +45 -> 1495 = 74.75%
        worker.processBatch();
        awaitEvents();
        assertThat(liveSpend.estimate("c1").alertsFired()).containsExactly(50);

        ingest(List.of(event("c1", "api_calls", "20000", day(3, 7))));  // well over 100%
        worker.processBatch();
        awaitEvents();
        var est = liveSpend.estimate("c1");
        assertThat(est.alertsFired()).containsExactly(50, 80, 100);
        assertThat(est.budgetUsedPercent()).isGreaterThan(new BigDecimal("100"));

        ingest(List.of(event("c1", "api_calls", "1", day(3, 8))));
        worker.processBatch();
        awaitEvents();
        assertThat(notifications.forCustomer("c1")).filteredOn(n -> n.get("type").equals("usage.threshold_reached")).hasSize(3);
    }
}

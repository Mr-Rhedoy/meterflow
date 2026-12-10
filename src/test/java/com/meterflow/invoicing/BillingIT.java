package com.meterflow.invoicing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.meterflow.catalogue.PlanVersionView;
import com.meterflow.invoicing.internal.CreditService;
import com.meterflow.invoicing.internal.SimulatorService;
import com.meterflow.invoicing.internal.TraceService;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Json;
import com.meterflow.subscriptions.ChangeTiming;
import com.meterflow.subscriptions.SubscriptionStatus;
import com.meterflow.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class BillingIT extends IntegrationTest {

    static final String PLAN_A = """
            {"charges":[
              {"type":"flat_fee","name":"Platform fee","amount":"1000"},
              {"type":"graduated","name":"API calls","metric":"api_calls","freeUnits":1000,
               "tiers":[{"upTo":10000,"unitPrice":"0.10"},{"upTo":null,"unitPrice":"0.05"}]},
              {"type":"package","name":"SMS","metric":"sms","packageSize":100,"packagePrice":"20"}]}""";

    static final String PLAN_B = """
            {"charges":[
              {"type":"flat_fee","name":"Platform fee","amount":"3000"},
              {"type":"per_unit","name":"API calls","metric":"api_calls","unitPrice":"0.04"}]}""";

    @Autowired TraceService trace;
    @Autowired CreditService credits;
    @Autowired SimulatorService simulator;

    PlanVersionView a;

    @BeforeEach
    void setUp() {
        standardMetrics();
        a = plan("plan-a", CurrencyCode.BDT, 0, PLAN_A);
    }

    private InvoiceView.Line line(InvoiceView inv, String descriptionStart) {
        return inv.lines().stream().filter(l -> l.description().startsWith(descriptionStart)).findFirst().orElseThrow();
    }

    @Test
    void billsAFullPeriodWithTaxAndEveryLineIsTraceable() {
        customerOn("c1", a, day(3, 1), "VAT15");
        clock.set(day(3, 25));
        var events = new ArrayList<>(List.of(
                event("c1", "api_calls", "1000", day(3, 2)),
                event("c1", "api_calls", "2000", day(3, 10)),
                event("c1", "api_calls", "3000", day(3, 20))));
        for (int i = 0; i < 250; i++) events.add(event("c1", "sms", "1", day(3, 5)));
        var result = ingest(events);
        assertThat(result.accepted()).isEqualTo(253);
        assertThat(ingestion.ingest(events.subList(0, 3)).duplicates()).isEqualTo(3); // resent: ignored

        clock.set(day(3, 31).plusSeconds(3600));
        ingest(List.of(event("c1", "api_calls", "777", day(3, 31).plusSeconds(60)))); // still March
        var aprilEvent = event("c1", "api_calls", "999", day(4, 1).plusSeconds(10));

        var run = runBilling(day(4, 1).plusSeconds(60));
        ingestion.ingest(List.of(aprilEvent));
        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.subscriptionsBilled()).isEqualTo(1);

        var inv = invoicesOf("c1").get(0);
        assertThat(inv.number()).startsWith("MF-2026-");
        assertThat(inv.status()).isIn(InvoiceStatus.FINALISED, InvoiceStatus.PAID);
        assertThat(inv.periodStart()).isEqualTo(day(3, 1));
        assertThat(inv.periodEnd()).isEqualTo(day(4, 1));
        // 1000 flat + (6777 - 1000 free) x 0.10 + ceil(250/100) x 20
        assertThat(line(inv, "Platform fee").amount()).isEqualByComparingTo("1000.00");
        assertThat(line(inv, "API calls").amount()).isEqualByComparingTo("577.70");
        assertThat(line(inv, "API calls").quantity()).isEqualByComparingTo("6777");
        assertThat(line(inv, "API calls").eventCount()).isEqualTo(4);
        assertThat(line(inv, "SMS").amount()).isEqualByComparingTo("60.00");
        assertThat(inv.subtotal()).isEqualByComparingTo("1637.70");
        assertThat(inv.taxTotal()).isEqualByComparingTo("245.66"); // 150 + 86.66 (86.655 rounded) + 9
        assertThat(inv.total()).isEqualByComparingTo("1883.36");
        assertThat(inv.lines()).allSatisfy(l -> assertThat(l.taxRule()).isEqualTo("VAT 15%"));

        @SuppressWarnings("unchecked")
        var verification = (Map<String, Object>) trace.trace(inv.id(), line(inv, "API calls").id()).get("verification");
        assertThat(verification.get("matches")).isEqualTo(true);
        assertThat(verification.get("eventsOnInvoiceNow")).isEqualTo(4L);

        // running again never bills twice
        var again = runBilling(day(4, 1).plusSeconds(60));
        assertThat(again.status()).isEqualTo("COMPLETED");
        runBilling(day(4, 2));
        assertThat(invoicesOf("c1")).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from usage_event where invoice_id is not null", Long.class)).isEqualTo(254); // the April event stays for the next period
    }

    @Test
    void lateEventsWithin72HoursBecomeAdjustmentsAndLaterOnesExpire() {
        customerOn("c1", a, day(3, 1), null);
        clock.set(day(3, 20));
        ingest(List.of(event("c1", "api_calls", "6000", day(3, 15))));
        runBilling(day(4, 1));
        assertThat(line(invoicesOf("c1").get(0), "API calls").amount()).isEqualByComparingTo("500.00");

        clock.set(day(4, 3));                       // 48h after close: adjustment
        ingest(List.of(event("c1", "api_calls", "2000", day(3, 20)), event("c1", "api_calls", "500", day(4, 2))));
        clock.set(day(4, 5));                       // 96h after close: too late
        ingest(List.of(event("c1", "api_calls", "9999", day(3, 21))));

        runBilling(day(5, 1));
        var april = invoicesOf("c1").get(1);
        var adj = line(april, "Late usage adjustment");
        assertThat(adj.kind()).isEqualTo(LineKind.ADJUSTMENT);
        assertThat(adj.amount()).isEqualByComparingTo("200.00"); // (8000-1000) x 0.10 - 500
        assertThat(adj.eventCount()).isEqualTo(1);
        assertThat(line(april, "API calls").amount()).isEqualByComparingTo("0.00"); // 500 inside the free 1000
        assertThat(jdbc.queryForObject("select billing_status from usage_event where quantity = 9999", String.class))
                .isEqualTo("EXPIRED");
        @SuppressWarnings("unchecked")
        var verification = (Map<String, Object>) trace.trace(april.id(), adj.id()).get("verification");
        assertThat(verification.get("matches")).isEqualTo(true);
    }

    @Test
    void lateAdjustmentsReCheckTheMinimumCommitment() {
        var m = plan("plan-min", CurrencyCode.BDT, 0, """
                {"charges":[{"type":"per_unit","name":"API calls","metric":"api_calls","unitPrice":"0.50"}],
                 "minimumCommitment":"1000"}""");
        customerOn("c1", m, day(3, 1), null);
        clock.set(day(3, 20));
        ingest(List.of(event("c1", "api_calls", "1000", day(3, 15))));     // 500, topped up to the 1000 minimum
        runBilling(day(4, 1));
        assertThat(invoicesOf("c1").get(0).subtotal()).isEqualByComparingTo("1000.00");

        clock.set(day(4, 2));                                               // late, within 72 h
        ingest(List.of(event("c1", "api_calls", "1500", day(3, 25))));     // March is now 2500 x 0.50 = 1250
        runBilling(day(5, 1));
        var april = invoicesOf("c1").get(1);
        BigDecimal adjustments = april.lines().stream().filter(l -> l.kind() == LineKind.ADJUSTMENT)
                .map(InvoiceView.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        // 1250 - 1000 already billed = 250 (not 750: the minimum top-up of 500 is given back)
        assertThat(adjustments).isEqualByComparingTo("250.00");
    }

    @Test
    void prepaidCreditsAreUsedFirstAndCreditNotesReduceWhatIsOwed() {
        customerOn("c1", a, day(3, 1), "VAT15");
        credits.topUp("c1", CurrencyCode.BDT, new BigDecimal("1000"), "prepaid");
        runBilling(day(4, 1)); // only the platform fee: 1000 + 150 VAT
        var inv = invoicesOf("c1").get(0);
        assertThat(inv.total()).isEqualByComparingTo("1150.00");
        assertThat(inv.creditsApplied()).isEqualByComparingTo("1000.00");
        assertThat(inv.amountDue()).isEqualByComparingTo("150.00");
        assertThat(credits.balance("c1", CurrencyCode.BDT).balance()).isEqualByComparingTo("0");

        var note = credits.issueCreditNote(inv.id(), new BigDecimal("200"), "disputed API spike");
        assertThat(note.number()).startsWith("CN-");
        var after = invoices.get(inv.id());
        assertThat(after.amountDue()).isEqualByComparingTo("0.00");
        assertThat(after.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(credits.balance("c1", CurrencyCode.BDT).balance()).isEqualByComparingTo("50.00"); // the rest
        assertThatThrownBy(() -> credits.issueCreditNote(inv.id(), new BigDecimal("1000"), "too much"))
                .hasMessageContaining("can still be credited");
    }

    @Test
    void immediateUpgradeProratesFixedFeesAndPricesUsagePerPlan() {
        var b = plan("plan-b", CurrencyCode.BDT, 0, PLAN_B);
        var sub = customerOn("c1", a, day(3, 1), null);
        clock.set(day(3, 10));
        ingest(List.of(event("c1", "api_calls", "3000", day(3, 5))));
        clock.set(day(3, 16));
        subscriptions.changePlan(sub.id(), b.id(), ChangeTiming.IMMEDIATE);
        ingest(List.of(event("c1", "api_calls", "1000", day(3, 16).plusSeconds(5))));

        runBilling(day(4, 1));
        var inv = invoicesOf("c1").get(0);
        var fixed = inv.lines().stream().filter(l -> l.kind() == LineKind.FIXED).toList();
        assertThat(fixed).hasSize(2);
        assertThat(fixed.get(0).amount()).isEqualByComparingTo("483.87");  // 1000 x 15/31
        assertThat(fixed.get(1).amount()).isEqualByComparingTo("1548.39"); // 3000 x 16/31
        assertThat(fixed.get(0).description()).contains("plan-a v1");
        assertThat(fixed.get(1).description()).contains("plan-b v1");
        var usage = inv.lines().stream().filter(l -> l.kind() == LineKind.USAGE && "api_calls".equals(l.metricCode())).toList();
        assertThat(usage.get(0).amount()).isEqualByComparingTo("200.00"); // (3000-1000) x 0.10 under plan A
        assertThat(usage.get(1).amount()).isEqualByComparingTo("40.00");  // 1000 x 0.04 under plan B
    }

    @Test
    void downgradeAtPeriodEndAppliesFromTheNextPeriod() {
        var b = plan("plan-b", CurrencyCode.BDT, 0, PLAN_B);
        var sub = customerOn("c1", a, day(3, 1), null);
        clock.set(day(3, 10));
        var changed = subscriptions.changePlan(sub.id(), b.id(), ChangeTiming.PERIOD_END);
        assertThat(changed.pendingPlanVersionId()).isEqualTo(b.id());
        runBilling(day(4, 1));
        assertThat(line(invoicesOf("c1").get(0), "Platform fee").amount()).isEqualByComparingTo("1000.00");
        var now = subscriptions.get(sub.id());
        assertThat(now.planVersionId()).isEqualTo(b.id());
        assertThat(now.currentPeriodStart()).isEqualTo(day(4, 1));
        runBilling(day(5, 1));
        assertThat(line(invoicesOf("c1").get(1), "Platform fee").amount()).isEqualByComparingTo("3000.00");
    }

    @Test
    void pausedDaysAreNotChargedFixedFees() {
        var sub = customerOn("c1", a, day(3, 1), null);
        clock.set(day(3, 11));
        subscriptions.pause(sub.id());
        assertThatThrownBy(() -> subscriptions.pause(sub.id())).hasMessageContaining("cannot pause a PAUSED");
        clock.set(day(3, 21));
        subscriptions.resume(sub.id());
        runBilling(day(4, 1));
        assertThat(line(invoicesOf("c1").get(0), "Platform fee").amount()).isEqualByComparingTo("677.42"); // 21/31
    }

    @Test
    void trialsConvertOrExpireAndTrialUsageIsFree() {
        var trialPlan = plan("trial-plan", CurrencyCode.BDT, 14, PLAN_A);
        customerOn("conv", trialPlan, day(3, 1), null);
        customers.create("exp", "exp", null, null);
        subscriptions.create("exp", trialPlan.id(), day(3, 1), false);
        clock.set(day(3, 5));
        ingest(List.of(event("conv", "api_calls", "50000", day(3, 4))));

        runBilling(day(3, 15).plusSeconds(1)); // trial ended: convert / expire, nothing invoiced yet
        var conv = subscriptions.current("conv").orElseThrow();
        assertThat(conv.status()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(conv.currentPeriodStart()).isEqualTo(day(3, 15));
        assertThat(subscriptions.forCustomer("exp").get(0).status()).isEqualTo(SubscriptionStatus.EXPIRED);
        assertThat(invoicesOf("conv")).isEmpty();

        clock.set(day(3, 20));
        ingest(List.of(event("conv", "api_calls", "2000", day(3, 20))));
        runBilling(day(4, 15));
        var inv = invoicesOf("conv").get(0);
        assertThat(line(inv, "API calls").amount()).isEqualByComparingTo("100.00"); // only post-trial usage
        assertThat(jdbc.queryForObject("select billing_status from usage_event where quantity = 50000", String.class))
                .isEqualTo("UNBILLABLE");
        assertThat(invoicesOf("exp")).isEmpty();
    }

    @Test
    void immediateCancellationIssuesAProratedFinalInvoice() {
        var sub = customerOn("c1", a, day(3, 1), null);
        clock.set(day(3, 11));
        subscriptions.cancel(sub.id(), ChangeTiming.IMMEDIATE);
        runBilling(day(3, 11).plusSeconds(10));
        var inv = invoicesOf("c1").get(0);
        assertThat(inv.periodEnd()).isEqualTo(day(3, 11));
        assertThat(line(inv, "Platform fee").amount()).isEqualByComparingTo("322.58"); // 10/31
        assertThat(subscriptions.get(sub.id()).billingActive()).isFalse();
        runBilling(day(5, 1));
        assertThat(invoicesOf("c1")).hasSize(1);
    }

    @Test
    void planEditsCreateVersionsAndTheSimulatorRepricesLastMonth() {
        var sub = customerOn("c1", a, day(3, 1), null);
        clock.set(day(3, 10));
        ingest(List.of(event("c1", "api_calls", "21000", day(3, 9))));
        var v2 = catalogue.newVersion("plan-a", null, null, Json.read("""
                {"charges":[{"type":"flat_fee","name":"Platform fee","amount":"1200"},
                            {"type":"per_unit","name":"API calls","metric":"api_calls","unitPrice":"0.03"}]}"""));
        assertThat(v2.version()).isEqualTo(2);
        assertThat(subscriptions.get(sub.id()).planVersionId()).isEqualTo(a.id()); // stays on v1

        runBilling(day(4, 1));
        var actual = invoicesOf("c1").get(0);
        // v1: free 1000 first, then tiers on the 20000 billable units: 1000 + 10000 x 0.10 + 10000 x 0.05
        assertThat(actual.total()).isEqualByComparingTo("2500.00");
        var sim = simulator.simulate("c1", "plan-a", 2, null, null);
        assertThat((BigDecimal) sim.get("total")).isEqualByComparingTo("1830.00"); // 1200 + 21000 x 0.03
        @SuppressWarnings("unchecked")
        var cmp = (Map<String, Object>) sim.get("actualInvoice");
        assertThat((BigDecimal) cmp.get("difference")).isEqualByComparingTo("-670.00");

        subscriptions.migrate(sub.id(), 2, ChangeTiming.IMMEDIATE);
        assertThat(subscriptions.get(sub.id()).planVersionId()).isEqualTo(v2.id());
    }

    @Test
    void allAggregationsFiltersSeatsAndMinimumCommitment() {
        var p = plan("mix", CurrencyCode.USD, 0, """
                {"charges":[
                  {"type":"per_seat","name":"Seats","metric":"seats","unitPrice":"10"},
                  {"type":"per_unit","name":"Peak storage","metric":"storage_gb","unitPrice":"0.5"},
                  {"type":"per_unit","name":"Unique users","metric":"users","unitPrice":"1"},
                  {"type":"per_unit","name":"Chat calls","metric":"chat_calls","unitPrice":"0.01"}],
                 "minimumCommitment":"200"}""");
        customerOn("c1", p, day(3, 1), null);
        clock.set(day(3, 20));
        ingest(List.of(
                event("c1", "seats", "5", day(3, 2)), event("c1", "seats", "8", day(3, 12)), event("c1", "seats", "6", day(3, 18)),
                event("c1", "storage_gb", "40", day(3, 3)), event("c1", "storage_gb", "90", day(3, 9)), event("c1", "storage_gb", "60", day(3, 15)),
                event("c1", "users", "1", day(3, 3), Map.of("user_id", "u1")),
                event("c1", "users", "1", day(3, 4), Map.of("user_id", "u2")),
                event("c1", "users", "1", day(3, 5), Map.of("user_id", "u1")),
                event("c1", "chat_calls", "100", day(3, 6), Map.of("endpoint", "/v1/chat", "region", "ap-south")),
                event("c1", "chat_calls", "50", day(3, 6), Map.of("endpoint", "/v1/chat/stream", "region", "ap-south")),
                event("c1", "chat_calls", "999", day(3, 6), Map.of("endpoint", "/v1/search", "region", "ap-south")),
                event("c1", "chat_calls", "999", day(3, 6), Map.of("endpoint", "/v1/chat", "region", "eu-west"))));
        runBilling(day(4, 1));
        var inv = invoicesOf("c1").get(0);
        assertThat(line(inv, "Seats").quantity()).isEqualByComparingTo("6");          // LATEST
        assertThat(line(inv, "Seats").amount()).isEqualByComparingTo("60.00");
        assertThat(line(inv, "Peak storage").quantity()).isEqualByComparingTo("90");   // MAX
        assertThat(line(inv, "Unique users").quantity()).isEqualByComparingTo("2");    // UNIQUE_COUNT
        assertThat(line(inv, "Chat calls").quantity()).isEqualByComparingTo("150");    // filters
        assertThat(line(inv, "Minimum commitment").amount()).isEqualByComparingTo("91.50"); // 200 - 108.50
        assertThat(inv.total()).isEqualByComparingTo("200.00");
        assertThat(inv.currency()).isEqualTo(CurrencyCode.USD);
    }

    @Test
    void currencyIsFixedPerSubscription() {
        var usd = plan("usd", CurrencyCode.USD, 0, PLAN_B);
        var sub = customerOn("c1", a, day(3, 1), null);
        assertThatThrownBy(() -> subscriptions.changePlan(sub.id(), usd.id(), ChangeTiming.IMMEDIATE))
                .hasMessageContaining("currency");
    }

    @Test
    void catchesUpSeveralMissedPeriodsInOneRun() {
        customerOn("c1", a, day(1, 1), null);
        clock.set(day(1, 1).plus(Duration.ofDays(1)));
        runBilling(day(4, 1).plusSeconds(1));
        assertThat(invoicesOf("c1")).extracting(InvoiceView::periodStart).containsExactly(day(1, 1), day(2, 1), day(3, 1));
    }
}

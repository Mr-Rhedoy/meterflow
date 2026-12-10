package com.meterflow.qa;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.invoicing.InvoiceView;
import com.meterflow.invoicing.LineKind;
import com.meterflow.metering.UsageEventInput;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * QA1 accuracy check, shared by the small version in the normal suite and the 1,000,000-event
 * version in the QA profile. Events: 3% duplicates (resent idempotency keys), 2% late arrivals
 * (March events ingested on 2 April, after March was invoiced, inside the 72 h window).
 * The expected bill is recomputed independently below with plain BigDecimal arithmetic.
 */
abstract class AccuracyCheck extends IntegrationTest {

    static final String PLAN = """
            {"charges":[
              {"type":"flat_fee","name":"Platform fee","amount":"500"},
              {"type":"graduated","name":"API calls","metric":"api_calls","freeUnits":10000,
               "tiers":[{"upTo":100000,"unitPrice":"0.0125"},{"upTo":null,"unitPrice":"0.0075"}]},
              {"type":"package","name":"SMS","metric":"sms","packageSize":1000,"packagePrice":"150"},
              {"type":"per_unit","name":"Peak storage","metric":"storage_gb","unitPrice":"2.5"},
              {"type":"per_unit","name":"Unique users","metric":"users","unitPrice":"0.75"}]}""";

    record Ev(String customer, String metric, BigDecimal qty, Instant at, String key, String user, boolean late) {
    }

    void runAccuracy(int totalEvents) {
        standardMetrics();
        var p = plan("acc", CurrencyCode.BDT, 0, PLAN);
        int customers = Math.max(10, totalEvents / 2000);
        for (int c = 0; c < customers; c++) customerOn("acc-" + c, p, day(3, 1), "VAT15");

        // ---- generate unique events
        Random rnd = new Random(20261208);
        String[] metricsByWeight = {"api_calls", "api_calls", "api_calls", "api_calls", "sms", "sms", "storage_gb", "users"};
        int duplicates = (int) Math.round(totalEvents * 0.03);
        int unique = totalEvents - duplicates;
        int lateCount = (int) Math.round(totalEvents * 0.02);
        List<Ev> uniqueEvents = new ArrayList<>(unique);
        long marchSeconds = Duration.between(day(3, 1), day(3, 31)).getSeconds();
        for (int i = 0; i < unique; i++) {
            String m = metricsByWeight[rnd.nextInt(metricsByWeight.length)];
            BigDecimal q = switch (m) {
                case "api_calls" -> BigDecimal.valueOf(1 + rnd.nextInt(60));
                case "storage_gb" -> BigDecimal.valueOf(rnd.nextInt(50000), 2);
                default -> BigDecimal.ONE;
            };
            uniqueEvents.add(new Ev("acc-" + rnd.nextInt(customers), m, q, day(3, 1).plusSeconds(rnd.nextLong(marchSeconds)),
                    "e" + i, "u" + rnd.nextInt(300), i < lateCount));
        }
        // ---- on-time stream with 3% duplicates mixed in
        List<UsageEventInput> onTime = new ArrayList<>(totalEvents);
        List<UsageEventInput> late = new ArrayList<>();
        for (Ev e : uniqueEvents) (e.late() ? late : onTime).add(input(e));
        for (int i = 0; i < duplicates; i++) {
            Ev e = uniqueEvents.get(rnd.nextInt(unique));
            (e.late() ? late : onTime).add(input(e));   // same idempotency key, sent again
        }
        java.util.Collections.shuffle(onTime, rnd);

        long t0 = System.nanoTime();
        clock.set(day(3, 31).plusSeconds(3600));
        var accepted = 0L;
        var dupes = 0L;
        for (int i = 0; i < onTime.size(); i += 1000) {
            var r = ingestion.ingest(onTime.subList(i, Math.min(onTime.size(), i + 1000)));
            accepted += r.accepted();
            dupes += r.duplicates();
            assertThat(r.rejected()).isEmpty();
        }
        System.out.printf("QA1: ingested %d events in %.1f s%n", onTime.size(), (System.nanoTime() - t0) / 1e9);

        var run1 = runBilling(day(4, 1));
        assertThat(run1.status()).isEqualTo("COMPLETED");
        clock.set(day(4, 2));                                        // 24 h after close
        for (int i = 0; i < late.size(); i += 1000) {
            var r = ingestion.ingest(late.subList(i, Math.min(late.size(), i + 1000)));
            accepted += r.accepted();
            dupes += r.duplicates();
        }
        var run2 = runBilling(day(5, 1));
        assertThat(run2.status()).isEqualTo("COMPLETED");
        System.out.printf("QA1: %d sent, %d accepted, %d duplicates ignored, %d late%n",
                onTime.size() + late.size(), accepted, dupes, lateCount);

        assertThat(accepted).isEqualTo(unique);
        assertThat(dupes).isEqualTo(duplicates);
        // zero events billed twice: every event belongs to exactly one invoice, none left over
        assertThat(jdbc.queryForObject("select count(*) from usage_event", Long.class)).isEqualTo(unique);
        assertThat(jdbc.queryForObject("select count(*) from usage_event where invoice_id is null", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from usage_event where billing_status = 'ADJUSTMENT'", Long.class))
                .isEqualTo(lateCount);

        // ---- independent recomputation of March per customer
        Map<String, Map<String, BigDecimal>> sums = new HashMap<>();
        Map<String, Map<String, Long>> counts = new HashMap<>();
        Map<String, Set<String>> users = new HashMap<>();
        for (Ev e : uniqueEvents) {
            sums.computeIfAbsent(e.customer(), k -> new HashMap<>());
            counts.computeIfAbsent(e.customer(), k -> new HashMap<>()).merge(e.metric(), 1L, Long::sum);
            var s = sums.get(e.customer());
            switch (e.metric()) {
                case "api_calls" -> s.merge("api_calls", e.qty(), BigDecimal::add);
                case "sms" -> s.merge("sms", BigDecimal.ONE, BigDecimal::add);
                case "storage_gb" -> s.merge("storage_gb", e.qty(), BigDecimal::max);
                case "users" -> users.computeIfAbsent(e.customer(), k -> new HashSet<>()).add(e.user());
                default -> throw new IllegalStateException();
            }
        }
        BigDecimal grandExpected = BigDecimal.ZERO, grandBilled = BigDecimal.ZERO;
        for (int c = 0; c < customers; c++) {
            String id = "acc-" + c;
            var s = sums.getOrDefault(id, Map.of());
            Map<String, BigDecimal> expected = new HashMap<>();
            expected.put("flat", new BigDecimal("500.00"));
            BigDecimal api = s.getOrDefault("api_calls", BigDecimal.ZERO).subtract(new BigDecimal("10000")).max(BigDecimal.ZERO);
            BigDecimal apiAmount = api.min(new BigDecimal("100000")).multiply(new BigDecimal("0.0125"))
                    .add(api.subtract(new BigDecimal("100000")).max(BigDecimal.ZERO).multiply(new BigDecimal("0.0075")));
            expected.put("api_calls", r2(apiAmount));
            BigDecimal packages = s.getOrDefault("sms", BigDecimal.ZERO).divide(new BigDecimal("1000"), 0, RoundingMode.CEILING);
            expected.put("sms", r2(packages.multiply(new BigDecimal("150"))));
            expected.put("storage_gb", r2(s.getOrDefault("storage_gb", BigDecimal.ZERO).multiply(new BigDecimal("2.5"))));
            expected.put("users", r2(BigDecimal.valueOf(users.getOrDefault(id, Set.of()).size()).multiply(new BigDecimal("0.75"))));

            var invs = invoicesOf(id);
            assertThat(invs).hasSize(2);
            InvoiceView march = invs.get(0), april = invs.get(1);
            Map<String, BigDecimal> billed = new HashMap<>();
            Map<String, Long> billedEvents = new HashMap<>();
            for (var l : march.lines()) {
                String key = l.metricCode() == null ? "flat" : l.metricCode();
                billed.merge(key, l.amount(), BigDecimal::add);
                if (l.eventCount() != null) billedEvents.merge(key, l.eventCount(), Long::sum);
            }
            for (var l : april.lines()) {
                if (l.kind() != LineKind.ADJUSTMENT) continue;
                billed.merge(l.metricCode(), l.amount(), BigDecimal::add);
                billedEvents.merge(l.metricCode(), l.eventCount(), Long::sum);
            }
            for (var e : expected.entrySet()) {
                assertThat(billed.getOrDefault(e.getKey(), BigDecimal.ZERO))
                        .as("%s %s", id, e.getKey()).isEqualByComparingTo(e.getValue());
                grandExpected = grandExpected.add(e.getValue());
            }
            for (var e : counts.getOrDefault(id, Map.of()).entrySet()) {
                assertThat(billedEvents.getOrDefault(e.getKey(), 0L)).as("%s %s events", id, e.getKey()).isEqualTo(e.getValue());
            }
            grandBilled = grandBilled.add(billed.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
            for (var inv : invs) checkTax(inv);
        }
        System.out.printf("QA1: %d customers, expected %s BDT, billed %s BDT (pre-tax, March incl. adjustments)%n",
                customers, grandExpected, grandBilled);
        assertThat(grandBilled).isEqualByComparingTo(grandExpected);
    }

    /** Invoice arithmetic recomputed from its lines: 15% VAT per line, rounded to the paisa. */
    private static void checkTax(InvoiceView inv) {
        BigDecimal subtotal = BigDecimal.ZERO, tax = BigDecimal.ZERO;
        for (var l : inv.lines()) {
            subtotal = subtotal.add(l.amount());
            BigDecimal t = r2(l.amount().multiply(new BigDecimal("0.15")));
            assertThat(l.taxAmount()).isEqualByComparingTo(t);
            tax = tax.add(t);
        }
        assertThat(inv.subtotal()).isEqualByComparingTo(subtotal);
        assertThat(inv.taxTotal()).isEqualByComparingTo(tax);
        assertThat(inv.total()).isEqualByComparingTo(subtotal.add(tax));
    }

    private static BigDecimal r2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static UsageEventInput input(Ev e) {
        return new UsageEventInput(e.customer(), e.metric(), e.qty(), e.at(), e.key(),
                e.metric().equals("users") ? Map.of("user_id", e.user()) : Map.of());
    }
}

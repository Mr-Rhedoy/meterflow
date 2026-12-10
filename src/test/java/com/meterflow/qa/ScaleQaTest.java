package com.meterflow.qa;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.invoicing.BillingRunResult;
import com.meterflow.invoicing.internal.BillingFaultInjector;
import com.meterflow.metering.UsageEventInput;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * QA2 + QA3 at full size. Run with: mvn test -Pqa
 * <ul>
 *   <li>QA3: 10,000 customers invoiced by one billing run; a second run is killed halfway and restarted</li>
 *   <li>QA2: HTTP ingestion at 2,000 events/s (batches of 100) measured alone and while the 10,000-customer
 *       billing run is in progress; p95 latency reported and checked against 100 ms</li>
 * </ul>
 */
@Tag("qa")
class ScaleQaTest extends IntegrationTest {

    @LocalServerPort int port;
    @Autowired BillingFaultInjector faults;

    static final int CUSTOMERS = Integer.getInteger("qa.customers", 10_000);
    static final int RATE = Integer.getInteger("qa.rate", 2_000);
    static final int BATCH = Integer.getInteger("qa.batch", 100);

    final HttpClient http = HttpClient.newBuilder().executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    final AtomicLong keySeq = new AtomicLong();

    @AfterEach
    void disarm() {
        faults.disarm();
    }

    @Test
    void tenThousandCustomersIngestionUnderLoadAndRestartAfterCrash() throws Exception {
        standardMetrics();
        var p = plan("scale", CurrencyCode.BDT, 0, AccuracyCheck.PLAN);
        long t = System.nanoTime();
        for (int i = 0; i < CUSTOMERS; i++) customerOn("s-" + i, p, day(3, 1), "VAT15");
        System.out.printf("setup: %d customers in %.1f s%n", CUSTOMERS, secs(t));

        clock.set(day(3, 30));
        Random rnd = new Random(1);
        List<UsageEventInput> march = new ArrayList<>();
        for (int i = 0; i < CUSTOMERS * 5; i++) {
            march.add(event("s-" + rnd.nextInt(CUSTOMERS), "api_calls", String.valueOf(1 + rnd.nextInt(500)),
                    day(3, 1).plusSeconds(rnd.nextInt(28 * 86400))));
        }
        ingest(march);

        // ---- QA2a: ingestion alone
        var alone = load(Duration.ofSeconds(30), day(3, 30));
        report("QA2 ingestion alone", alone);

        // ---- QA3 + QA2b: billing run while ingestion continues
        clock.set(day(4, 1));
        var loadDuringRun = CompletableFuture.supplyAsync(() -> load(Duration.ofSeconds(45), day(4, 1)));
        Thread.sleep(2000);
        long runStart = System.nanoTime();
        BillingRunResult run = billingRuns.run(day(4, 1));
        double runSecs = secs(runStart);
        var during = loadDuringRun.get(5, TimeUnit.MINUTES);
        System.out.printf("QA3 billing run: %s, %d subscriptions billed, %d invoices finalised in %.1f s%n",
                run.status(), run.subscriptionsBilled(), run.invoicesFinalised(), runSecs);
        report("QA2 ingestion during billing run", during);
        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.subscriptionsBilled()).isEqualTo(CUSTOMERS);
        assertThat(runSecs).isLessThanOrEqualTo(600);
        awaitEvents(Duration.ofMinutes(10));

        // ---- QA3 restart: kill the April run halfway, restart it
        clock.set(day(4, 20));
        List<UsageEventInput> april = new ArrayList<>();
        for (int i = 0; i < CUSTOMERS * 2; i++) {
            april.add(event("s-" + rnd.nextInt(CUSTOMERS), "sms", "1", day(4, 1).plusSeconds(rnd.nextInt(18 * 86400))));
        }
        ingest(april);
        clock.set(day(5, 1));
        faults.failAfter(CUSTOMERS / 2);
        long killStart = System.nanoTime();
        var killed = billingRuns.run(day(5, 1));
        long invoicesAfterCrash = count("select count(*) from invoice where period_start = '2026-04-01T00:00:00Z'");
        faults.disarm();
        var restarted = billingRuns.run(day(5, 1));
        System.out.printf("QA3 restart: first attempt %s with %d April invoices committed, restart %s; total %.1f s%n",
                killed.status(), invoicesAfterCrash, restarted.status(), secs(killStart));
        assertThat(killed.status()).isEqualTo("FAILED");
        assertThat(restarted.status()).isEqualTo("COMPLETED");
        assertThat(count("select count(*) from invoice")).isEqualTo(2L * CUSTOMERS);
        assertThat(count("select count(*) from (select 1 from invoice group by subscription_id, period_start having count(*) > 1) d")).isZero();
        assertThat(count("select count(*) from usage_event where invoice_id is null and occurred_at < '2026-05-01'")).isZero();

        assertThat(alone.p95()).as("p95 ingestion latency alone (ms)").isLessThanOrEqualTo(100);
        assertThat(during.p95()).as("p95 ingestion latency during billing (ms)").isLessThanOrEqualTo(100);
    }

    record LoadResult(int requests, int events, int errors, double seconds, long p50, long p95, long p99, long max) {
        double eventsPerSecond() {
            return events / seconds;
        }
    }

    /** Sends BATCH-sized requests at a fixed rate of RATE events/s, each on its own virtual thread. */
    LoadResult load(Duration duration, Instant eventTime) {
        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger events = new AtomicInteger();
        long intervalNanos = (long) (1e9 * BATCH / RATE);
        long start = System.nanoTime();
        long end = start + duration.toNanos();
        List<CompletableFuture<Void>> inflight = new ArrayList<>();
        Random rnd = new Random();
        for (long next = start; next < end; next += intervalNanos) {
            long sleep = next - System.nanoTime();
            if (sleep > 0) sleepNanos(sleep);
            String body = batchJson(rnd, eventTime);
            var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/events/batch"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            long sent = System.nanoTime();
            inflight.add(http.sendAsync(req, HttpResponse.BodyHandlers.discarding()).thenAccept(r -> {
                latencies.add((System.nanoTime() - sent) / 1_000_000);
                if (r.statusCode() != 202) errors.incrementAndGet();
                else events.addAndGet(BATCH);
            }).exceptionally(ex -> {
                errors.incrementAndGet();
                return null;
            }));
        }
        CompletableFuture.allOf(inflight.toArray(CompletableFuture[]::new)).join();
        double secs = (System.nanoTime() - start) / 1e9;
        List<Long> sorted = new ArrayList<>(latencies);
        Collections.sort(sorted);
        return new LoadResult(sorted.size(), events.get(), errors.get(), secs, pct(sorted, 50), pct(sorted, 95),
                pct(sorted, 99), sorted.isEmpty() ? 0 : sorted.get(sorted.size() - 1));
    }

    String batchJson(Random rnd, Instant at) {
        StringBuilder sb = new StringBuilder("{\"events\":[");
        for (int i = 0; i < BATCH; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"customerId\":\"s-").append(rnd.nextInt(CUSTOMERS)).append("\",\"metric\":\"api_calls\",\"quantity\":")
                    .append(1 + rnd.nextInt(50)).append(",\"timestamp\":\"").append(at.minusSeconds(rnd.nextInt(3600)))
                    .append("\",\"idempotencyKey\":\"load-").append(keySeq.incrementAndGet())
                    .append("\",\"properties\":{\"region\":\"ap-south\"}}");
        }
        return sb.append("]}").toString();
    }

    static void report(String label, LoadResult r) {
        System.out.printf("%s: %d requests, %d events (%.0f events/s), errors %d, latency ms p50 %d / p95 %d / p99 %d / max %d%n",
                label, r.requests(), r.events(), r.eventsPerSecond(), r.errors(), r.p50(), r.p95(), r.p99(), r.max());
    }

    static long pct(List<Long> sorted, int p) {
        if (sorted.isEmpty()) return 0;
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(p / 100.0 * sorted.size()) - 1));
    }

    static void sleepNanos(long n) {
        try {
            TimeUnit.NANOSECONDS.sleep(n);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static double secs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1e9;
    }

    long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }
}

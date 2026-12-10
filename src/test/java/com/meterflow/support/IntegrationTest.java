package com.meterflow.support;

import static org.awaitility.Awaitility.await;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.catalogue.PlanVersionView;
import com.meterflow.invoicing.BillingRunResult;
import com.meterflow.invoicing.InvoiceApi;
import com.meterflow.invoicing.InvoiceView;
import com.meterflow.invoicing.internal.BillingRunService;
import com.meterflow.metering.Aggregation;
import com.meterflow.metering.IngestionResult;
import com.meterflow.metering.IngestionService;
import com.meterflow.metering.MetricDefinition;
import com.meterflow.metering.MetricService;
import com.meterflow.metering.UsageEventInput;
import com.meterflow.metering.internal.IngestionWorker;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Json;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.SubscriptionService;
import com.meterflow.subscriptions.SubscriptionView;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Base class for integration tests against a real PostgreSQL database (see README). Every test
 * starts from empty tables and a clock set to {@link #T0}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(IntegrationTest.ClockConfig.class)
public abstract class IntegrationTest {

    public static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(T0);
        }
    }

    @Autowired protected MutableClock clock;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected MetricService metrics;
    @Autowired protected PlanCatalogue catalogue;
    @Autowired protected CustomerService customers;
    @Autowired protected SubscriptionService subscriptions;
    @Autowired protected IngestionService ingestion;
    @Autowired protected IngestionWorker worker;
    @Autowired protected BillingRunService billingRuns;
    @Autowired protected InvoiceApi invoices;
    @Autowired protected CacheManager caches;

    private static final AtomicLong keys = new AtomicLong();

    @BeforeEach
    void resetDatabase() {
        try {
            awaitEvents(Duration.ofSeconds(10));
        } catch (org.awaitility.core.ConditionTimeoutException e) {
            // a listener of the previous test failed; its publication is discarded with the data
        }
        jdbc.execute("""
                truncate usage_event, billable_metric, plan_version, plan, tax_rule, customer, subscription,
                  subscription_phase, subscription_pause, invoice_line, invoice, credit_wallet, credit_ledger, credit_note,
                  budget, budget_alert, payment_method, payment_attempt, dunning_case, account_standing, notification,
                  webhook_attempt, webhook_delivery, webhook_endpoint, event_publication,
                  batch_step_execution_context, batch_job_execution_context, batch_step_execution,
                  batch_job_execution_params, batch_job_execution, batch_job_instance
                restart identity cascade""");
        caches.getCacheNames().forEach(n -> caches.getCache(n).clear());
        clock.set(T0);
    }

    /** Waits until every published event has been handled by its listeners. */
    protected void awaitEvents() {
        awaitEvents(Duration.ofSeconds(30));
    }

    protected void awaitEvents(Duration max) {
        await().atMost(max).pollInterval(Duration.ofMillis(50)).until(() ->
                jdbc.queryForObject("select count(*) from event_publication where completion_date is null", Long.class) == 0);
    }

    // ------------------------------------------------------------------ fixtures

    protected void standardMetrics() {
        metrics.define(new MetricDefinition("api_calls", "API calls", Aggregation.SUM, null, Map.of()));
        metrics.define(new MetricDefinition("sms", "SMS", Aggregation.COUNT, null, Map.of()));
        metrics.define(new MetricDefinition("storage_gb", "Storage", Aggregation.MAX, null, Map.of()));
        metrics.define(new MetricDefinition("seats", "Seats", Aggregation.LATEST, null, Map.of()));
        metrics.define(new MetricDefinition("users", "Users", Aggregation.UNIQUE_COUNT, "user_id", Map.of()));
        metrics.define(new MetricDefinition("chat_calls", "Chat calls", Aggregation.SUM, null,
                Map.of("endpoint", List.of("/v1/chat", "/v1/chat/stream"), "region", "ap-south")));
        catalogue.defineTaxRule("VAT15", "VAT", new BigDecimal("0.15"));
    }

    protected PlanVersionView plan(String code, CurrencyCode currency, int trialDays, String json) {
        return catalogue.createPlan(code, code, currency, trialDays, Json.read(json));
    }

    protected SubscriptionView customerOn(String customerId, PlanVersionView plan, Instant start, String taxRule) {
        customers.create(customerId, customerId, customerId + "@example.com", taxRule);
        return subscriptions.create(customerId, plan.id(), start, true);
    }

    protected UsageEventInput event(String customer, String metric, String qty, Instant at) {
        return new UsageEventInput(customer, metric, new BigDecimal(qty), at, "k" + keys.incrementAndGet(), Map.of());
    }

    protected UsageEventInput event(String customer, String metric, String qty, Instant at, Map<String, Object> props) {
        return new UsageEventInput(customer, metric, new BigDecimal(qty), at, "k" + keys.incrementAndGet(), props);
    }

    protected IngestionResult ingest(List<UsageEventInput> events) {
        IngestionResult last = null;
        List<UsageEventInput> all = new ArrayList<>(events);
        for (int i = 0; i < all.size(); i += IngestionService.MAX_BATCH) {
            last = ingestion.ingest(all.subList(i, Math.min(all.size(), i + IngestionService.MAX_BATCH)));
        }
        return last;
    }

    protected BillingRunResult runBilling(Instant at) {
        clock.set(at);
        BillingRunResult r = billingRuns.run(at);
        awaitEvents();
        return r;
    }

    protected List<InvoiceView> invoicesOf(String customer) {
        return invoices.forCustomer(customer).reversed();
    }

    protected static Instant day(int month, int day) {
        return Instant.parse(String.format("2026-%02d-%02dT00:00:00Z", month, day));
    }
}

package com.meterflow.demo;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.metering.Aggregation;
import com.meterflow.metering.IngestionService;
import com.meterflow.metering.MetricDefinition;
import com.meterflow.metering.MetricService;
import com.meterflow.metering.UsageEventInput;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Json;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.SubscriptionService;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("demo")
class DemoDataLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataLoader.class);

    private final MetricService metrics;
    private final PlanCatalogue catalogue;
    private final CustomerService customers;
    private final SubscriptionService subscriptions;
    private final IngestionService ingestion;
    private final Clock clock;

    DemoDataLoader(MetricService metrics, PlanCatalogue catalogue, CustomerService customers,
                   SubscriptionService subscriptions, IngestionService ingestion, Clock clock) {
        this.metrics = metrics;
        this.catalogue = catalogue;
        this.customers = customers;
        this.subscriptions = subscriptions;
        this.ingestion = ingestion;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (metrics.exists("api_calls")) {
            log.info("Demo data already present");
            return;
        }
        metrics.define(new MetricDefinition("api_calls", "API calls", Aggregation.SUM, null, Map.of()));
        metrics.define(new MetricDefinition("chat_api_calls", "Chat endpoint calls", Aggregation.SUM, null,
                Map.of("endpoint", List.of("/v1/chat", "/v1/chat/stream"))));
        metrics.define(new MetricDefinition("ai_tokens", "AI tokens", Aggregation.SUM, null, Map.of()));
        metrics.define(new MetricDefinition("sms_sent", "SMS sent", Aggregation.COUNT, null, Map.of()));
        metrics.define(new MetricDefinition("storage_gb", "Peak storage (GB)", Aggregation.MAX, null, Map.of()));
        metrics.define(new MetricDefinition("active_seats", "Active seats", Aggregation.LATEST, null, Map.of()));
        metrics.define(new MetricDefinition("monthly_active_users", "Unique users", Aggregation.UNIQUE_COUNT, "user_id", Map.of()));
        catalogue.defineTaxRule("VAT15", "VAT", new BigDecimal("0.15"));
        catalogue.defineTaxRule("NONE", "No tax", BigDecimal.ZERO);

        catalogue.createPlan("starter-bdt", "Starter (BDT)", CurrencyCode.BDT, 0, Json.read("""
                {"charges":[
                  {"type":"flat_fee","name":"Platform fee","amount":"1500"},
                  {"type":"graduated","name":"API calls","metric":"api_calls","freeUnits":10000,
                   "tiers":[{"upTo":100000,"unitPrice":"0.05"},{"upTo":null,"unitPrice":"0.03"}]},
                  {"type":"package","name":"SMS (per 1,000)","metric":"sms_sent","packageSize":1000,"packagePrice":"300"},
                  {"type":"per_unit","name":"Storage","metric":"storage_gb","unitPrice":"12"}
                ]}"""));
        catalogue.createPlan("growth-usd", "Growth (USD)", CurrencyCode.USD, 14, Json.read("""
                {"charges":[
                  {"type":"flat_fee","name":"Platform fee","amount":"49"},
                  {"type":"volume","name":"AI tokens","metric":"ai_tokens",
                   "tiers":[{"upTo":1000000,"unitPrice":"0.000020"},{"upTo":10000000,"unitPrice":"0.000015"},{"upTo":null,"unitPrice":"0.000010"}]},
                  {"type":"per_seat","name":"Seats","metric":"active_seats","unitPrice":"8"},
                  {"type":"per_unit","name":"Unique users","metric":"monthly_active_users","unitPrice":"0.02"}
                ],
                 "minimumCommitment":"100"}"""));
        // version 2 of starter: cheaper API calls, SMS per unit - shows plan versions + simulator
        catalogue.newVersion("starter-bdt", null, null, Json.read("""
                {"charges":[
                  {"type":"flat_fee","name":"Platform fee","amount":"1800"},
                  {"type":"volume","name":"API calls","metric":"api_calls","freeUnits":20000,
                   "tiers":[{"upTo":100000,"unitPrice":"0.04"},{"upTo":null,"unitPrice":"0.025"}]},
                  {"type":"per_unit","name":"SMS","metric":"sms_sent","unitPrice":"0.28"},
                  {"type":"per_unit","name":"Storage","metric":"storage_gb","unitPrice":"10"}
                ]}"""));

        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant start = now.minus(Duration.ofDays(10));
        customers.create("acme", "Acme Ltd (Dhaka)", "billing@acme.example", "VAT15");
        customers.create("globex", "Globex Inc", "ap@globex.example", "NONE");
        subscriptions.create("acme", catalogue.version("starter-bdt", 1).id(), start, true);
        subscriptions.create("globex", catalogue.version("growth-usd", 1).id(), start, true);

        Random rnd = new Random(42);
        List<UsageEventInput> batch = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            Instant t = start.plusSeconds(rnd.nextInt((int) Duration.between(start, now).getSeconds()));
            batch.add(new UsageEventInput("acme", "api_calls", BigDecimal.valueOf(10 + rnd.nextInt(40)), t, "demo-api-" + i,
                    Map.of("endpoint", rnd.nextBoolean() ? "/v1/chat" : "/v1/search", "region", "ap-south")));
            if (i % 3 == 0) batch.add(new UsageEventInput("acme", "sms_sent", BigDecimal.ONE, t, "demo-sms-" + i, Map.of()));
            if (batch.size() >= 900) {
                ingestion.ingest(batch);
                batch.clear();
            }
        }
        batch.add(new UsageEventInput("acme", "storage_gb", new BigDecimal("42.5"), now.minusSeconds(3600), "demo-storage-1", Map.of()));
        for (int i = 0; i < 400; i++) {
            Instant t = start.plusSeconds(rnd.nextInt((int) Duration.between(start, now).getSeconds()));
            batch.add(new UsageEventInput("globex", "ai_tokens", BigDecimal.valueOf(500 + rnd.nextInt(5000)), t, "demo-tok-" + i,
                    Map.of("user_id", "u" + rnd.nextInt(60))));
            batch.add(new UsageEventInput("globex", "monthly_active_users", BigDecimal.ONE, t, "demo-mau-" + i,
                    Map.of("user_id", "u" + rnd.nextInt(60))));
        }
        batch.add(new UsageEventInput("globex", "active_seats", BigDecimal.valueOf(12), now.minusSeconds(7200), "demo-seats-1", Map.of()));
        for (int i = 0; i < batch.size(); i += IngestionService.MAX_BATCH) {
            ingestion.ingest(batch.subList(i, Math.min(batch.size(), i + IngestionService.MAX_BATCH)));
        }
        log.info("Demo data loaded: customers acme (BDT, VAT 15%) and globex (USD, 14-day trial). Open /spend.html?customer=acme");
    }
}

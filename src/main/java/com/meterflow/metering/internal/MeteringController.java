package com.meterflow.metering.internal;

import com.meterflow.metering.IngestionResult;
import com.meterflow.metering.IngestionService;
import com.meterflow.metering.MetricDefinition;
import com.meterflow.metering.MetricService;
import com.meterflow.metering.UsageEventInput;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class MeteringController {

    private final IngestionService ingestion;
    private final MetricService metrics;

    private final com.meterflow.metering.UsageQuery usage;
    private final IngestionWorker worker;

    MeteringController(IngestionService ingestion, MetricService metrics, com.meterflow.metering.UsageQuery usage,
                       IngestionWorker worker) {
        this.ingestion = ingestion;
        this.metrics = metrics;
        this.usage = usage;
        this.worker = worker;
    }

    record BatchRequest(@NotNull List<UsageEventInput> events) {
    }

    /** FR1: up to 1,000 events per request; duplicates (same customer + idempotency key) are ignored. */
    @PostMapping("/events/batch")
    ResponseEntity<IngestionResult> ingest(@RequestBody BatchRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ingestion.ingest(request.events()));
    }

    @GetMapping("/events")
    List<com.meterflow.metering.UsageQuery.RecentEvent> recent(@org.springframework.web.bind.annotation.RequestParam(required = false) String customerId,
                                                        @org.springframework.web.bind.annotation.RequestParam(defaultValue = "100") int limit) {
        return usage.recent(customerId, Math.min(limit, 1000));
    }

    /** Runs the queue worker now (normally every 2 s) so live estimates update immediately. */
    @PostMapping("/events/process-queue")
    java.util.Map<String, Object> processQueue() {
        return java.util.Map.of("processed", worker.processBatch());
    }

    @PostMapping("/metrics")
    ResponseEntity<MetricDefinition> define(@RequestBody MetricDefinition definition) {
        return ResponseEntity.status(HttpStatus.CREATED).body(metrics.define(definition));
    }

    @GetMapping("/metrics")
    List<MetricDefinition> list() {
        return metrics.list();
    }

    @GetMapping("/metrics/{code}")
    MetricDefinition get(@PathVariable String code) {
        return metrics.get(code);
    }
}

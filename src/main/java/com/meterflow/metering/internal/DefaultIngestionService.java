package com.meterflow.metering.internal;

import com.meterflow.metering.CustomerAccessPolicy;
import com.meterflow.metering.IngestionResult;
import com.meterflow.metering.IngestionService;
import com.meterflow.metering.MetricService;
import com.meterflow.metering.UsageEventInput;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.Json;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultIngestionService implements IngestionService {

    private final EventSink sink;
    private final MetricService metrics;
    private final List<CustomerAccessPolicy> policies;
    private final Clock clock;
    private final Duration maxAge;
    private final Duration maxFutureSkew;

    DefaultIngestionService(EventSink sink, MetricService metrics, List<CustomerAccessPolicy> policies, Clock clock,
                            @Value("${meterflow.ingestion.max-event-age:P40D}") Duration maxAge,
                            @Value("${meterflow.ingestion.max-future-skew:PT5M}") Duration maxFutureSkew) {
        this.sink = sink;
        this.metrics = metrics;
        this.policies = policies;
        this.clock = clock;
        this.maxAge = maxAge;
        this.maxFutureSkew = maxFutureSkew;
    }

    @Override
    @Transactional
    public IngestionResult ingest(List<UsageEventInput> events) {
        if (events == null || events.isEmpty()) throw ApiException.badRequest("events must not be empty");
        if (events.size() > MAX_BATCH) {
            throw ApiException.badRequest("at most " + MAX_BATCH + " events per request, got " + events.size());
        }
        Instant now = clock.instant();
        Set<String> customers = new LinkedHashSet<>();
        for (var e : events) if (e != null && e.customerId() != null) customers.add(e.customerId());
        Map<String, String> vetoed = new HashMap<>();
        for (var p : policies) vetoed.putAll(p.rejectedCustomers(customers));

        List<IngestionResult.Rejection> rejected = new ArrayList<>();
        List<EventStore.Row> rows = new ArrayList<>(events.size());
        for (int i = 0; i < events.size(); i++) {
            var e = events.get(i);
            String reason = validate(e, now, vetoed);
            if (reason != null) {
                rejected.add(new IngestionResult.Rejection(i, e == null ? null : e.idempotencyKey(), reason));
                continue;
            }
            BigDecimal qty = e.quantity() == null ? BigDecimal.ONE : e.quantity();
            rows.add(new EventStore.Row(e.customerId(), e.metric(), qty, e.timestamp(), e.idempotencyKey(),
                    Json.write(e.properties() == null ? Map.of() : e.properties())));
        }
        var out = sink.write(rows, now);
        return new IngestionResult(events.size(), out.inserted(), out.duplicates(), rejected, out.queued(), out.transport());
    }

    private String validate(UsageEventInput e, Instant now, Map<String, String> vetoed) {
        if (e == null) return "event is null";
        if (e.customerId() == null || e.customerId().isBlank()) return "customerId is required";
        if (e.idempotencyKey() == null || e.idempotencyKey().isBlank()) return "idempotencyKey is required";
        if (e.idempotencyKey().length() > 128) return "idempotencyKey longer than 128";
        if (e.timestamp() == null) return "timestamp is required";
        if (e.quantity() != null && e.quantity().signum() < 0) return "quantity must be >= 0";
        if (e.timestamp().isAfter(now.plus(maxFutureSkew))) return "timestamp is in the future";
        if (e.timestamp().isBefore(now.minus(maxAge))) return "timestamp older than " + maxAge.toDays() + " days";
        if (!metrics.exists(e.metric())) return "unknown metric " + e.metric();
        String veto = vetoed.get(e.customerId());
        if (veto != null) return veto;
        return null;
    }
}

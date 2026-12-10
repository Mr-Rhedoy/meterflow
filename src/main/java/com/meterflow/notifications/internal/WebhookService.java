package com.meterflow.notifications.internal;

import com.meterflow.invoicing.InvoiceFinalised;
import com.meterflow.invoicing.UsageThresholdReached;
import com.meterflow.payments.PaymentFailed;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Webhooks (FR9), Observer pattern: listens to domain events and fans them out to subscribed
 * endpoints. Deliveries are stored first (one per endpoint and event id, so a redelivered event is
 * not sent twice), then sent by a dispatcher with exponential backoff. Every attempt is logged;
 * any delivery can be replayed by hand.
 */
@Service
public class WebhookService {

    public static final String INVOICE_FINALISED = "invoice.finalised";
    public static final String PAYMENT_FAILED = "payment.failed";
    public static final String THRESHOLD_REACHED = "usage.threshold_reached";

    private final WebhookEndpointRepository endpoints;
    private final WebhookDeliveryRepository deliveries;
    private final WebhookAttemptRepository attempts;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final int maxAttempts;
    private final Duration baseBackoff;

    WebhookService(WebhookEndpointRepository endpoints, WebhookDeliveryRepository deliveries,
                   WebhookAttemptRepository attempts, TransactionTemplate tx, Clock clock,
                   @Value("${meterflow.webhooks.max-attempts:8}") int maxAttempts,
                   @Value("${meterflow.webhooks.base-backoff:PT30S}") Duration baseBackoff) {
        this.endpoints = endpoints;
        this.deliveries = deliveries;
        this.attempts = attempts;
        this.tx = tx;
        this.clock = clock;
        this.maxAttempts = maxAttempts;
        this.baseBackoff = baseBackoff;
    }

    // ---------------------------------------------------------------- observers

    @ApplicationModuleListener
    void on(InvoiceFinalised e) {
        enqueue(INVOICE_FINALISED, INVOICE_FINALISED + ":" + e.invoiceId(), e);
    }

    @ApplicationModuleListener
    void on(PaymentFailed e) {
        enqueue(PAYMENT_FAILED, PAYMENT_FAILED + ":" + e.invoiceId() + ":" + e.attemptNo(), e);
    }

    @ApplicationModuleListener
    void on(UsageThresholdReached e) {
        enqueue(THRESHOLD_REACHED, THRESHOLD_REACHED + ":" + e.customerId() + ":" + e.periodStart().getEpochSecond()
                + ":" + e.thresholdPercent(), e);
    }

    void enqueue(String type, String eventId, Object data) {
        Instant now = clock.instant();
        for (WebhookEndpoint ep : endpoints.findByActiveTrue()) {
            if (!ep.accepts(type) || deliveries.existsByEndpointIdAndEventId(ep.id, eventId)) continue;
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", eventId);
            payload.put("type", type);
            payload.put("createdAt", now);
            payload.put("data", data);
            var d = new WebhookDelivery();
            d.id = UUID.randomUUID();
            d.endpointId = ep.id;
            d.eventType = type;
            d.eventId = eventId;
            d.payload = Json.write(payload);
            d.status = "PENDING";
            d.nextAttemptAt = now;
            d.createdAt = now;
            deliveries.save(d);
        }
    }

    // ---------------------------------------------------------------- dispatcher

    @Scheduled(fixedDelayString = "${meterflow.webhooks.dispatch-interval:2000}")
    public int dispatchDue() {
        List<UUID> due = deliveries.findDue(clock.instant());
        for (UUID id : due) send(id, false);
        return due.size();
    }

    /** Replays a delivery now, whatever its status (FR9 "replayable by hand"). */
    public Map<String, Object> replay(UUID deliveryId) {
        if (!deliveries.existsById(deliveryId)) throw ApiException.notFound("delivery " + deliveryId);
        send(deliveryId, true);
        return delivery(deliveryId);
    }

    private void send(UUID deliveryId, boolean manual) {
        var d = deliveries.findById(deliveryId).orElseThrow();
        var ep = endpoints.findById(d.endpointId).orElseThrow();
        long started = System.nanoTime();
        long ts = clock.instant().getEpochSecond();
        Integer code = null;
        String error = null;
        try {
            var req = HttpRequest.newBuilder(URI.create(ep.url)).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("MeterFlow-Event", d.eventType)
                    .header("MeterFlow-Delivery", d.id.toString())
                    .header("MeterFlow-Signature", WebhookSigner.sign(ep.secret, ts, d.payload))
                    .POST(HttpRequest.BodyPublishers.ofString(d.payload)).build();
            code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (Exception e) {
            error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        Integer status = code;
        String err = error;
        tx.executeWithoutResult(s -> record(deliveryId, status, err, ms, manual));
    }

    private void record(UUID deliveryId, Integer code, String error, long ms, boolean manual) {
        var d = deliveries.findById(deliveryId).orElseThrow();
        Instant now = clock.instant();
        d.attempts++;
        var a = new WebhookAttempt();
        a.id = UUID.randomUUID();
        a.deliveryId = d.id;
        a.attemptNo = d.attempts;
        a.statusCode = code;
        a.error = error;
        a.durationMs = ms;
        a.manual = manual;
        a.attemptedAt = now;
        attempts.save(a);
        d.lastStatusCode = code;
        boolean ok = code != null && code >= 200 && code < 300;
        if (ok) {
            d.status = "DELIVERED";
            d.deliveredAt = now;
            d.nextAttemptAt = null;
        } else if (!manual) {
            if (d.attempts >= maxAttempts) {
                d.status = "FAILED";
                d.nextAttemptAt = null;
            } else {
                d.nextAttemptAt = now.plus(backoff(d.attempts));
            }
        }
        deliveries.save(d);
    }

    /** 30 s, 1 min, 2 min, 4 min ... capped at 6 hours. */
    Duration backoff(int attemptsSoFar) {
        long factor = 1L << Math.min(20, attemptsSoFar - 1);
        Duration d = baseBackoff.multipliedBy(factor);
        return d.compareTo(Duration.ofHours(6)) > 0 ? Duration.ofHours(6) : d;
    }

    // ---------------------------------------------------------------- management

    @Transactional
    public Map<String, Object> register(String url, String secret, String eventTypes) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw ApiException.badRequest("url must be http(s)");
        }
        var ep = new WebhookEndpoint();
        ep.id = UUID.randomUUID();
        ep.url = url;
        ep.secret = secret != null ? secret : "whsec_" + HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        ep.eventTypes = eventTypes == null || eventTypes.isBlank() ? "*" : eventTypes;
        ep.active = true;
        ep.createdAt = clock.instant();
        endpoints.save(ep);
        return Map.of("id", ep.id, "url", ep.url, "secret", ep.secret, "eventTypes", ep.eventTypes);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> endpoints() {
        return endpoints.findAll().stream().map(ep -> Map.<String, Object>of("id", ep.id, "url", ep.url,
                "eventTypes", ep.eventTypes, "active", ep.active)).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> deliveries() {
        return deliveries.findTop200ByOrderByCreatedAtDesc().stream().map(this::summary).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> delivery(UUID id) {
        var d = deliveries.findById(id).orElseThrow(() -> ApiException.notFound("delivery " + id));
        Map<String, Object> out = new LinkedHashMap<>(summary(d));
        out.put("payload", Json.read(d.payload));
        out.put("attemptLog", attempts.findByDeliveryIdOrderByAttemptNoAsc(id).stream().map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("attemptNo", a.attemptNo);
            m.put("statusCode", a.statusCode);
            m.put("error", a.error);
            m.put("durationMs", a.durationMs);
            m.put("manual", a.manual);
            m.put("at", a.attemptedAt);
            return m;
        }).toList());
        return out;
    }

    private Map<String, Object> summary(WebhookDelivery d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.id);
        m.put("endpointId", d.endpointId);
        m.put("eventType", d.eventType);
        m.put("eventId", d.eventId);
        m.put("status", d.status);
        m.put("attempts", d.attempts);
        m.put("lastStatusCode", d.lastStatusCode);
        m.put("nextAttemptAt", d.nextAttemptAt);
        m.put("createdAt", d.createdAt);
        m.put("deliveredAt", d.deliveredAt);
        return m;
    }
}

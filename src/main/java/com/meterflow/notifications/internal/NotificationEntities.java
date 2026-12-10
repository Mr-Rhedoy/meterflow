package com.meterflow.notifications.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

@Entity
@Table(name = "notification")
class Notification {
    @Id
    UUID id;
    @Column(name = "customer_id")
    String customerId;
    String type;
    String subject;
    String body;
    @Column(name = "created_at")
    Instant createdAt;
}

@Entity
@Table(name = "webhook_endpoint")
class WebhookEndpoint {
    @Id
    UUID id;
    String url;
    String secret;
    @Column(name = "event_types")
    String eventTypes;
    boolean active;
    @Column(name = "created_at")
    Instant createdAt;

    boolean accepts(String type) {
        if (!active) return false;
        for (String t : eventTypes.split(",")) if (t.trim().equals("*") || t.trim().equals(type)) return true;
        return false;
    }
}

@Entity
@Table(name = "webhook_delivery")
class WebhookDelivery {
    @Id
    UUID id;
    @Column(name = "endpoint_id")
    UUID endpointId;
    @Column(name = "event_type")
    String eventType;
    @Column(name = "event_id")
    String eventId;
    String payload;
    String status;
    int attempts;
    @Column(name = "next_attempt_at")
    Instant nextAttemptAt;
    @Column(name = "last_status_code")
    Integer lastStatusCode;
    @Column(name = "created_at")
    Instant createdAt;
    @Column(name = "delivered_at")
    Instant deliveredAt;
}

@Entity
@Table(name = "webhook_attempt")
class WebhookAttempt {
    @Id
    UUID id;
    @Column(name = "delivery_id")
    UUID deliveryId;
    @Column(name = "attempt_no")
    int attemptNo;
    @Column(name = "status_code")
    Integer statusCode;
    String error;
    @Column(name = "duration_ms")
    long durationMs;
    boolean manual;
    @Column(name = "attempted_at")
    Instant attemptedAt;
}

interface NotificationRepository extends JpaRepository<Notification, UUID> {
    List<Notification> findByCustomerIdOrderByCreatedAtAsc(String customerId);

    List<Notification> findTop300ByOrderByCreatedAtDesc();
}

interface WebhookEndpointRepository extends JpaRepository<WebhookEndpoint, UUID> {
    List<WebhookEndpoint> findByActiveTrue();
}

interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, UUID> {
    @Query("select d.id from WebhookDelivery d where d.status = 'PENDING' and d.nextAttemptAt <= :now order by d.nextAttemptAt")
    List<UUID> findDue(Instant now);

    boolean existsByEndpointIdAndEventId(UUID endpointId, String eventId);

    List<WebhookDelivery> findTop200ByOrderByCreatedAtDesc();

    List<WebhookDelivery> findByEventTypeOrderByCreatedAtAsc(String eventType);
}

interface WebhookAttemptRepository extends JpaRepository<WebhookAttempt, UUID> {
    List<WebhookAttempt> findByDeliveryIdOrderByAttemptNoAsc(UUID deliveryId);
}

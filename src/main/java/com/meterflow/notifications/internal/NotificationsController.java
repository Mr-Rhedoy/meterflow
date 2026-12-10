package com.meterflow.notifications.internal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class NotificationsController {

    private final NotificationService notifications;
    private final WebhookService webhooks;

    NotificationsController(NotificationService notifications, WebhookService webhooks) {
        this.notifications = notifications;
        this.webhooks = webhooks;
    }

    record EndpointRequest(String url, String secret, String eventTypes) {
    }

    @GetMapping("/customers/{id}/notifications")
    List<Map<String, Object>> notifications(@PathVariable String id) {
        return notifications.forCustomer(id);
    }

    @GetMapping("/notifications")
    List<Map<String, Object>> recent() {
        return notifications.recent();
    }

    @PostMapping("/webhooks/endpoints")
    Map<String, Object> register(@RequestBody EndpointRequest r) {
        return webhooks.register(r.url(), r.secret(), r.eventTypes());
    }

    @GetMapping("/webhooks/endpoints")
    List<Map<String, Object>> endpoints() {
        return webhooks.endpoints();
    }

    @GetMapping("/webhooks/deliveries")
    List<Map<String, Object>> deliveries() {
        return webhooks.deliveries();
    }

    @GetMapping("/webhooks/deliveries/{id}")
    Map<String, Object> delivery(@PathVariable UUID id) {
        return webhooks.delivery(id);
    }

    @PostMapping("/webhooks/deliveries/{id}/replay")
    Map<String, Object> replay(@PathVariable UUID id) {
        return webhooks.replay(id);
    }
}

package com.meterflow.notifications.internal;

import com.meterflow.invoicing.InvoiceFinalised;
import com.meterflow.invoicing.UsageThresholdReached;
import com.meterflow.payments.AccountStatusChanged;
import com.meterflow.payments.PaymentFailed;
import com.meterflow.payments.PaymentSucceeded;
import com.meterflow.subscriptions.CustomerService;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Customer notifications at every billing and dunning step. E-mail is mocked: stored and logged. */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final CustomerService customers;
    private final Clock clock;

    NotificationService(NotificationRepository notifications, CustomerService customers, Clock clock) {
        this.notifications = notifications;
        this.customers = customers;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(InvoiceFinalised e) {
        notify(e.customerId(), "invoice.finalised", "Your invoice " + e.number() + " is ready",
                "Total " + e.currency() + " " + e.total() + ", amount due " + e.currency() + " " + e.amountDue() + ".");
    }

    @ApplicationModuleListener
    void on(PaymentFailed e) {
        String next = e.nextRetryAt() == null ? "No further automatic retries." : "We will retry on " + e.nextRetryAt() + ".";
        notify(e.customerId(), "payment.failed", "Payment failed (attempt " + (e.attemptNo() + 1) + ")",
                "We could not charge " + e.currency() + " " + e.amount() + ": " + e.reason() + ". " + next);
    }

    @ApplicationModuleListener
    void on(PaymentSucceeded e) {
        notify(e.customerId(), "payment.succeeded", "Payment received",
                "Thank you, we received " + e.currency() + " " + e.amount() + ".");
    }

    @ApplicationModuleListener
    void on(AccountStatusChanged e) {
        String msg = switch (e.to()) {
            case DUNNING -> "A payment failed; we will retry automatically.";
            case PAST_DUE -> "Your account is past due. Please update your payment method.";
            case SUSPENDED -> "Your account is suspended until the outstanding balance is paid.";
            case ACTIVE -> "Your account is active again. Thank you.";
        };
        notify(e.customerId(), "account." + e.to().name().toLowerCase(), "Account status: " + e.to(), msg);
    }

    @ApplicationModuleListener
    void on(UsageThresholdReached e) {
        notify(e.customerId(), "usage.threshold_reached", e.thresholdPercent() + "% of your budget reached",
                "Estimated spend " + e.currency() + " " + e.estimate() + " of budget " + e.currency() + " " + e.budget() + ".");
    }

    private void notify(String customerId, String type, String subject, String body) {
        var n = new Notification();
        n.id = UUID.randomUUID();
        n.customerId = customerId;
        n.type = type;
        n.subject = subject;
        n.body = body;
        n.createdAt = clock.instant();
        notifications.save(n);
        String email = customers.get(customerId).email();
        log.info("[mock e-mail] to={} subject=\"{}\" body=\"{}\"", email == null ? customerId : email, subject, body);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> recent() {
        return notifications.findTop300ByOrderByCreatedAtDesc().stream().map(n -> Map.<String, Object>of(
                "customerId", n.customerId, "type", n.type, "subject", n.subject, "body", n.body, "at", n.createdAt)).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> forCustomer(String customerId) {
        return notifications.findByCustomerIdOrderByCreatedAtAsc(customerId).stream().map(n -> Map.<String, Object>of(
                "type", n.type, "subject", n.subject, "body", n.body, "at", n.createdAt)).toList();
    }
}

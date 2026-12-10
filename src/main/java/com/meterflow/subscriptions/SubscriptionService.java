package com.meterflow.subscriptions;

import com.meterflow.shared.Period;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Public API of the subscriptions module (used by REST, invoicing and the billing run). */
public interface SubscriptionService {

    SubscriptionView create(String customerId, UUID planVersionId, Instant startAt, boolean autoConvert);

    SubscriptionView changePlan(UUID subscriptionId, UUID planVersionId, ChangeTiming timing);

    /** Moves a subscription to another version of the same plan (FR10). */
    SubscriptionView migrate(UUID subscriptionId, int version, ChangeTiming timing);

    SubscriptionView pause(UUID subscriptionId);

    SubscriptionView resume(UUID subscriptionId);

    SubscriptionView cancel(UUID subscriptionId, ChangeTiming timing);

    /** Converts or expires trials whose end has passed. Returns how many changed. */
    int processTrials();

    SubscriptionView get(UUID subscriptionId);

    Optional<SubscriptionView> current(String customerId);

    List<SubscriptionView> forCustomer(String customerId);

    /** All subscriptions, newest first, optionally filtered by status. */
    List<SubscriptionView> list(SubscriptionStatus status);

    // ---------------------------------------------------------------- billing support

    /** Keyset page of subscriptions due for billing in one partition (hash of customer id). */
    List<UUID> dueForBilling(Instant now, int partition, int gridSize, UUID afterId, int limit);

    /** Plan segments of any period of the subscription (current or historical). */
    List<BillingSegment> segments(UUID subscriptionId, Period period);

    /**
     * Rolls the subscription into its next period after the period starting at {@code periodStart}
     * was invoiced: applies scheduled plan changes and period-end cancellations.
     * Must run in the same transaction that stores the invoice.
     */
    void advancePeriod(UUID subscriptionId, Instant periodStart);
}

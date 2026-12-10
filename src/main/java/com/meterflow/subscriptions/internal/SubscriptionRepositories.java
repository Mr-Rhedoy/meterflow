package com.meterflow.subscriptions.internal;

import com.meterflow.subscriptions.SubscriptionStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CustomerRepository extends JpaRepository<CustomerEntity, String> {
    @Query("select c.id from CustomerEntity c where c.id in :ids")
    List<String> findExistingIds(Collection<String> ids);
}

interface SubscriptionRepository extends JpaRepository<SubscriptionEntity, UUID> {
    List<SubscriptionEntity> findByCustomerIdOrderByCreatedAtDesc(String customerId);

    Optional<SubscriptionEntity> findFirstByCustomerIdAndStatusIn(String customerId, Collection<SubscriptionStatus> statuses);

    List<SubscriptionEntity> findByStatusAndTrialEndLessThanEqual(SubscriptionStatus status, Instant now);

    @Query(value = """
            select id from subscription
             where billing_active and current_period_end <= :now
               and mod(abs(hashtext(customer_id)), :grid) = :partition
               and id > :after
             order by id limit :limit
            """, nativeQuery = true)
    List<UUID> findDue(Instant now, int partition, int grid, UUID after, int limit);
}

interface PhaseRepository extends JpaRepository<PhaseEntity, UUID> {
    List<PhaseEntity> findBySubscriptionIdOrderByStartsAtAsc(UUID subscriptionId);
}

interface PauseRepository extends JpaRepository<PauseEntity, UUID> {
    List<PauseEntity> findBySubscriptionIdOrderByStartsAtAsc(UUID subscriptionId);
}

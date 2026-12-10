package com.meterflow.payments.internal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface PaymentMethodRepository extends JpaRepository<PaymentMethod, String> {
}

interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {
    List<PaymentAttempt> findByCustomerIdOrderByAttemptedAtDesc(String customerId);

    long countByInvoiceId(UUID invoiceId);
}

interface DunningCaseRepository extends JpaRepository<DunningCase, UUID> {
    Optional<DunningCase> findByInvoiceId(UUID invoiceId);

    List<DunningCase> findByCustomerIdOrderByFirstFailedAtDesc(String customerId);

    List<DunningCase> findTop500ByOrderByFirstFailedAtDesc();

    List<DunningCase> findByCustomerIdAndStateNot(String customerId, DunningCase.State state);

    @Query("select d.id from DunningCase d where d.state <> 'RESOLVED' and d.nextActionAt <= :now order by d.nextActionAt")
    List<UUID> findDue(Instant now);
}

interface AccountStandingRepository extends JpaRepository<AccountStanding, String> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AccountStanding a where a.customerId = :id")
    Optional<AccountStanding> lockById(String id);

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "insert into account_standing (customer_id, status, updated_at, version) values (:id, 'ACTIVE', now(), 0) on conflict do nothing",
            nativeQuery = true)
    void ensureExists(String id);

    @Query("select a.customerId from AccountStanding a where a.status = com.meterflow.payments.AccountStatus.SUSPENDED and a.customerId in :ids")
    List<String> findSuspended(Collection<String> ids);
}

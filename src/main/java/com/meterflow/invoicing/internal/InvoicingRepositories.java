package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.InvoiceStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface InvoiceRepository extends JpaRepository<Invoice, UUID> {
    boolean existsBySubscriptionIdAndPeriodStart(UUID subscriptionId, Instant periodStart);

    List<Invoice> findByCustomerIdOrderByPeriodStartDesc(String customerId);

    @Query("select i from Invoice i where i.subscriptionId = :sub and i.periodEnd > :after and i.periodStart < :before order by i.periodStart")
    List<Invoice> findPriorPeriods(UUID sub, Instant after, Instant before);

    @Query("select i.id from Invoice i where i.status = :status and i.periodEnd <= :until and i.id > :after order by i.id")
    List<UUID> findIdsByStatusAfter(InvoiceStatus status, Instant until, UUID after, Limit limit);

    Optional<Invoice> findFirstByCustomerIdAndStatusInOrderByPeriodStartDesc(String customerId, List<InvoiceStatus> statuses);

    long countByCreatedAtGreaterThanEqual(Instant since);
}

interface InvoiceLineRepository extends JpaRepository<InvoiceLine, UUID> {
    List<InvoiceLine> findByInvoiceIdOrderByPositionAsc(UUID invoiceId);
}

package com.meterflow.invoicing.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface CreditWalletRepository extends JpaRepository<CreditWallet, WalletId> {
}

interface CreditLedgerRepository extends JpaRepository<CreditLedgerEntry, UUID> {
    List<CreditLedgerEntry> findByCustomerIdOrderByCreatedAtDesc(String customerId);
}

interface CreditNoteRepository extends JpaRepository<CreditNote, UUID> {
    List<CreditNote> findByInvoiceIdOrderByCreatedAt(UUID invoiceId);
}

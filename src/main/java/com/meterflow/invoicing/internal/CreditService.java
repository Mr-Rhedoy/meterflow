package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.InvoiceStatus;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Prepaid credit wallets (used before charging) and credit notes for disputes (FR6). */
@Service
public class CreditService {

    private final CreditWalletRepository wallets;
    private final CreditLedgerRepository ledger;
    private final CreditNoteRepository notes;
    private final InvoiceRepository invoices;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    CreditService(CreditWalletRepository wallets, CreditLedgerRepository ledger, CreditNoteRepository notes,
                  InvoiceRepository invoices, JdbcTemplate jdbc, Clock clock) {
        this.wallets = wallets;
        this.ledger = ledger;
        this.notes = notes;
        this.invoices = invoices;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Balance(String customerId, CurrencyCode currency, BigDecimal balance) {
    }

    public record CreditNoteView(UUID id, String number, UUID invoiceId, BigDecimal amount, String reason,
                                 boolean refundedToWallet, java.time.Instant createdAt) {
    }

    @Transactional
    public Balance topUp(String customerId, CurrencyCode currency, BigDecimal amount, String reason) {
        if (amount == null || amount.signum() <= 0) throw ApiException.badRequest("amount must be positive");
        Money m = Money.of(amount, currency);
        move(customerId, currency, m, reason == null ? "prepaid top-up" : reason, null);
        return balance(customerId, currency);
    }

    @Transactional(readOnly = true)
    public Balance balance(String customerId, CurrencyCode currency) {
        return wallets.findById(new WalletId(customerId, currency))
                .map(w -> new Balance(customerId, currency, w.balance))
                .orElse(new Balance(customerId, currency, Money.zero(currency).amount()));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> ledger(String customerId) {
        return ledger.findByCustomerIdOrderByCreatedAtDesc(customerId).stream().map(e -> Map.<String, Object>of(
                "amount", e.amount, "currency", e.currency, "reason", e.reason,
                "invoiceId", e.invoiceId == null ? "" : e.invoiceId.toString(), "at", e.createdAt)).toList();
    }

    /** Called while finalising: uses wallet balance against the amount due. */
    void applyTo(Invoice inv) {
        Money due = inv.money(inv.amountDue);
        if (!due.isPositive()) return;
        var wallet = wallets.findById(new WalletId(inv.customerId, inv.currency)).orElse(null);
        if (wallet == null || wallet.balance.signum() <= 0) return;
        Money used = due.min(inv.money(wallet.balance));
        move(inv.customerId, inv.currency, used.negate(), "applied to invoice", inv.id);
        inv.creditsApplied = inv.money(inv.creditsApplied).plus(used).amount();
        inv.amountDue = due.minus(used).amount();
    }

    @Transactional
    public CreditNoteView issueCreditNote(UUID invoiceId, BigDecimal amount, String reason) {
        Invoice inv = invoices.findById(invoiceId).orElseThrow(() -> ApiException.notFound("invoice " + invoiceId));
        if (inv.status != InvoiceStatus.FINALISED && inv.status != InvoiceStatus.PAID) {
            throw ApiException.conflict("credit notes need a finalised invoice, this one is " + inv.status);
        }
        if (amount == null || amount.signum() <= 0) throw ApiException.badRequest("amount must be positive");
        Money credit = inv.money(amount);
        Money creditable = inv.money(inv.total).minus(inv.money(inv.creditNotesTotal));
        if (credit.compareTo(creditable) > 0) throw ApiException.badRequest("at most " + creditable + " can still be credited");
        Money toWallet = credit;
        if (inv.status == InvoiceStatus.FINALISED) {
            Money reduce = credit.min(inv.money(inv.amountDue));
            inv.amountDue = inv.money(inv.amountDue).minus(reduce).amount();
            toWallet = credit.minus(reduce);
            if (inv.money(inv.amountDue).isZero()) {
                inv.status = InvoiceStatus.PAID;
                inv.paidAt = clock.instant();
            }
        }
        inv.creditNotesTotal = inv.money(inv.creditNotesTotal).plus(credit).amount();
        invoices.save(inv);
        if (toWallet.isPositive()) move(inv.customerId, inv.currency, toWallet, "credit note on " + inv.number, inv.id);
        var n = new CreditNote();
        n.id = UUID.randomUUID();
        n.number = "CN-" + String.format("%06d", jdbc.queryForObject("select nextval('credit_note_number_seq')", Long.class));
        n.invoiceId = inv.id;
        n.amount = credit.amount();
        n.reason = reason == null ? "dispute" : reason;
        n.refundedToWallet = toWallet.isPositive();
        n.createdAt = clock.instant();
        notes.save(n);
        return view(n);
    }

    @Transactional(readOnly = true)
    public List<CreditNoteView> creditNotes(UUID invoiceId) {
        return notes.findByInvoiceIdOrderByCreatedAt(invoiceId).stream().map(CreditService::view).toList();
    }

    private void move(String customerId, CurrencyCode currency, Money amount, String reason, UUID invoiceId) {
        var id = new WalletId(customerId, currency);
        var w = wallets.findById(id).orElseGet(() -> {
            var nw = new CreditWallet();
            nw.id = id;
            nw.balance = Money.zero(currency).amount();
            return nw;
        });
        Money next = Money.of(w.balance, currency).plus(amount);
        if (next.isNegative()) throw ApiException.conflict("insufficient credit");
        w.balance = next.amount();
        wallets.save(w);
        var e = new CreditLedgerEntry();
        e.id = UUID.randomUUID();
        e.customerId = customerId;
        e.currency = currency;
        e.amount = amount.amount();
        e.reason = reason;
        e.invoiceId = invoiceId;
        e.createdAt = clock.instant();
        ledger.save(e);
    }

    private static CreditNoteView view(CreditNote n) {
        return new CreditNoteView(n.id, n.number, n.invoiceId, n.amount, n.reason, n.refundedToWallet, n.createdAt);
    }
}

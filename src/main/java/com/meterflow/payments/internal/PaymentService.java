package com.meterflow.payments.internal;

import com.meterflow.invoicing.InvoiceApi;
import com.meterflow.invoicing.InvoiceFinalised;
import com.meterflow.invoicing.InvoiceStatus;
import com.meterflow.invoicing.InvoiceView;
import com.meterflow.metering.CustomerAccessPolicy;
import com.meterflow.payments.AccountStandingApi;
import com.meterflow.payments.AccountStatus;
import com.meterflow.payments.AccountStatusChanged;
import com.meterflow.payments.PaymentFailed;
import com.meterflow.payments.PaymentSucceeded;
import com.meterflow.shared.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentService implements AccountStandingApi, CustomerAccessPolicy {

    private final InvoiceApi invoices;
    private final MockPaymentProvider provider;
    private final PaymentMethodRepository methods;
    private final PaymentAttemptRepository attempts;
    private final DunningCaseRepository cases;
    private final AccountStandingRepository standings;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final List<Integer> retryDays;
    private final int suspendAfterDays;

    PaymentService(InvoiceApi invoices, MockPaymentProvider provider, PaymentMethodRepository methods,
                   PaymentAttemptRepository attempts, DunningCaseRepository cases, AccountStandingRepository standings,
                   ApplicationEventPublisher events, TransactionTemplate tx, Clock clock,
                   @Value("${meterflow.dunning.retry-days:1,3,7}") List<Integer> retryDays,
                   @Value("${meterflow.dunning.suspend-after-days:14}") int suspendAfterDays) {
        this.invoices = invoices;
        this.provider = provider;
        this.methods = methods;
        this.attempts = attempts;
        this.cases = cases;
        this.standings = standings;
        this.events = events;
        this.tx = tx;
        this.clock = clock;
        this.retryDays = retryDays;
        this.suspendAfterDays = suspendAfterDays;
    }

    // ---------------------------------------------------------------- triggers

    /** First charge attempt when an invoice is finalised (async, via the event publication registry). */
    @ApplicationModuleListener
    void on(InvoiceFinalised e) {
        if (e.amountDue().signum() <= 0) return;
        if (cases.findByInvoiceId(e.invoiceId()).isPresent() || attempts.countByInvoiceId(e.invoiceId()) > 0) return;
        Instant now = clock.instant();
        InvoiceView inv = invoices.get(e.invoiceId());
        if (charge(inv, 0, now)) return;
        var c = new DunningCase();
        c.id = UUID.randomUUID();
        c.invoiceId = inv.id();
        c.customerId = inv.customerId();
        c.state = DunningCase.State.RETRYING;
        c.firstFailedAt = now;
        c.retriesDone = 0;
        c.nextActionAt = retryAt(c, 0);
        cases.save(c);
        refreshStanding(c.customerId, "payment failed for invoice " + inv.number());
    }

    /** Runs every due dunning action (scheduled every minute; tests call it after moving the clock). */
    @Scheduled(fixedDelayString = "${meterflow.dunning.check-interval:60000}")
    public int processDue() {
        List<UUID> due = cases.findDue(clock.instant());
        for (UUID id : due) {
            tx.executeWithoutResult(s -> {
                DunningCase c = cases.findById(id).orElseThrow();
                Instant now = clock.instant();
                if (c.nextActionAt == null || c.nextActionAt.isAfter(now)) return;
                c.behaviour().onTimer(c, now, context());
                cases.save(c);
                refreshStanding(c.customerId, "dunning " + c.state.name().toLowerCase().replace('_', ' '));
            });
        }
        return due.size();
    }

    /** Manual payment / retry now (e.g. after the customer fixed their card). */
    @Transactional
    public Map<String, Object> payNow(UUID invoiceId) {
        InvoiceView inv = invoices.get(invoiceId);
        if (inv.status() != InvoiceStatus.FINALISED) throw ApiException.conflict("invoice is " + inv.status());
        Instant now = clock.instant();
        var c = cases.findByInvoiceId(invoiceId).orElse(null);
        int attemptNo = (int) attempts.countByInvoiceId(invoiceId);
        boolean paid = charge(inv, attemptNo, now);
        if (paid && c != null) {
            c.behaviour().onPaid(c, now, context());
            cases.save(c);
            refreshStanding(c.customerId, "payment received for invoice " + inv.number());
        }
        return Map.of("invoiceId", invoiceId, "paid", paid);
    }

    @Transactional
    public void setPaymentMethod(String customerId, String token) {
        var m = methods.findById(customerId).orElseGet(PaymentMethod::new);
        m.customerId = customerId;
        m.token = token;
        m.updatedAt = clock.instant();
        methods.save(m);
        retryOpenCases(customerId);
    }

    /** A new card retries every unpaid invoice of the customer straight away (reactivation, FR8). */
    private void retryOpenCases(String customerId) {
        Instant now = clock.instant();
        for (var c : cases.findByCustomerIdAndStateNot(customerId, DunningCase.State.RESOLVED)) {
            InvoiceView inv = invoices.get(c.invoiceId);
            boolean paid = inv.status() == InvoiceStatus.PAID
                    || (inv.status() == InvoiceStatus.FINALISED && charge(inv, (int) attempts.countByInvoiceId(inv.id()), now));
            if (paid) {
                c.behaviour().onPaid(c, now, context());
                cases.save(c);
                refreshStanding(customerId, "payment received after payment method update");
            }
        }
    }

    // ---------------------------------------------------------------- dunning context

    private DunningState.Context context() {
        return new DunningState.Context() {
            public boolean charge(DunningCase c, int attemptNo, Instant now) {
                InvoiceView inv = invoices.get(c.invoiceId);
                if (inv.status() == InvoiceStatus.PAID) return true; // settled meanwhile (e.g. credit note)
                return PaymentService.this.charge(inv, attemptNo, now);
            }

            public Instant retryAt(DunningCase c, int n) {
                return PaymentService.this.retryAt(c, n);
            }

            public Instant suspendAt(DunningCase c) {
                return c.firstFailedAt.plus(Duration.ofDays(suspendAfterDays));
            }

            public void resolve(DunningCase c, Instant now) {
                c.state = DunningCase.State.RESOLVED;
                c.resolvedAt = now;
                c.nextActionAt = null;
            }
        };
    }

    private Instant retryAt(DunningCase c, int n) {
        return n < retryDays.size() ? c.firstFailedAt.plus(Duration.ofDays(retryDays.get(n))) : null;
    }

    private boolean charge(InvoiceView inv, int attemptNo, Instant now) {
        String token = methods.findById(inv.customerId()).map(m -> m.token).orElse(null);
        var result = provider.charge(inv.customerId(), token, inv.amountDue());
        var a = new PaymentAttempt();
        a.id = UUID.randomUUID();
        a.invoiceId = inv.id();
        a.customerId = inv.customerId();
        a.amount = inv.amountDue();
        a.currency = inv.currency();
        a.attemptNo = attemptNo;
        a.succeeded = result.success();
        a.failureReason = result.failureReason();
        a.attemptedAt = now;
        attempts.save(a);
        if (result.success()) {
            invoices.markPaid(inv.id(), now);
            events.publishEvent(new PaymentSucceeded(inv.id(), inv.customerId(), inv.amountDue(), inv.currency(), attemptNo, now));
        } else {
            Instant next = null;
            var c = cases.findByInvoiceId(inv.id()).orElse(null);
            int retryIndex = attemptNo; // attempt 0 -> retry 0 next, attempt k -> retry k next
            Instant first = c == null ? now : c.firstFailedAt;
            if (retryIndex < retryDays.size()) next = first.plus(Duration.ofDays(retryDays.get(retryIndex)));
            events.publishEvent(new PaymentFailed(inv.id(), inv.customerId(), inv.amountDue(), inv.currency(), attemptNo,
                    result.failureReason(), next, now));
        }
        return result.success();
    }

    /**
     * Account status is the worst state of the customer's open dunning cases. The standing row is
     * locked first, so concurrent payment events for one customer are applied one at a time.
     */
    private void refreshStanding(String customerId, String reason) {
        standings.ensureExists(customerId);
        var st = standings.lockById(customerId).orElseThrow();
        AccountStatus target = AccountStatus.ACTIVE;
        for (var c : cases.findByCustomerIdAndStateNot(customerId, DunningCase.State.RESOLVED)) {
            AccountStatus s = switch (c.state) {
                case RETRYING -> AccountStatus.DUNNING;
                case PAST_DUE -> AccountStatus.PAST_DUE;
                case SUSPENDED -> AccountStatus.SUSPENDED;
                case RESOLVED -> AccountStatus.ACTIVE;
            };
            if (s.ordinal() > target.ordinal()) target = s;
        }
        AccountStatus from = st.status;
        if (from == target) return;
        st.status = target;
        st.updatedAt = clock.instant();
        standings.save(st);
        events.publishEvent(new AccountStatusChanged(customerId, from, target, reason, clock.instant()));
    }

    // ---------------------------------------------------------------- queries & SPI

    @Override
    @Transactional(readOnly = true)
    public AccountStatus status(String customerId) {
        return standings.findById(customerId).map(s -> s.status).orElse(AccountStatus.ACTIVE);
    }

    /** Suspended accounts may not send usage until they pay. */
    @Override
    public Map<String, String> rejectedCustomers(Collection<String> customerIds) {
        Map<String, String> out = new HashMap<>();
        for (String id : standings.findSuspended(customerIds)) out.put(id, "account suspended for non-payment");
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> allCases() {
        return cases.findTop500ByOrderByFirstFailedAtDesc().stream().map(c -> Map.<String, Object>of(
                "invoiceId", c.invoiceId, "customerId", c.customerId, "state", c.state, "retriesDone", c.retriesDone,
                "firstFailedAt", c.firstFailedAt, "nextActionAt", c.nextActionAt == null ? "" : c.nextActionAt.toString(),
                "accountStatus", status(c.customerId))).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> overview(String customerId) {
        return Map.of(
                "status", status(customerId),
                "paymentMethod", methods.findById(customerId).map(m -> m.token).orElse("none"),
                "attempts", attempts.findByCustomerIdOrderByAttemptedAtDesc(customerId).stream().map(a -> Map.of(
                        "invoiceId", a.invoiceId, "attemptNo", a.attemptNo, "amount", a.amount, "currency", a.currency,
                        "succeeded", a.succeeded, "failureReason", a.failureReason == null ? "" : a.failureReason,
                        "at", a.attemptedAt)).toList(),
                "dunningCases", cases.findByCustomerIdOrderByFirstFailedAtDesc(customerId).stream().map(c -> Map.of(
                        "invoiceId", c.invoiceId, "state", c.state, "retriesDone", c.retriesDone,
                        "firstFailedAt", c.firstFailedAt,
                        "nextActionAt", c.nextActionAt == null ? "" : c.nextActionAt.toString())).toList());
    }
}

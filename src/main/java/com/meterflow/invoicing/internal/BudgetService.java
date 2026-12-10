package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.LiveSpendView;
import com.meterflow.invoicing.UsageThresholdReached;
import com.meterflow.metering.UsageRecorded;
import com.meterflow.shared.ApiException;
import com.meterflow.subscriptions.SubscriptionService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Customer budgets with alerts at 50%, 80% and 100% of the budget, each fired once per period. */
@Service
public class BudgetService {

    static final int[] THRESHOLDS = {50, 80, 100};

    private final BudgetRepository budgets;
    private final LiveSpendService liveSpend;
    private final SubscriptionService subscriptions;
    private final ApplicationEventPublisher events;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    BudgetService(BudgetRepository budgets, LiveSpendService liveSpend, SubscriptionService subscriptions,
                  ApplicationEventPublisher events, JdbcTemplate jdbc, Clock clock) {
        this.budgets = budgets;
        this.liveSpend = liveSpend;
        this.subscriptions = subscriptions;
        this.events = events;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public LiveSpendView setBudget(String customerId, BigDecimal amount) {
        var sub = subscriptions.current(customerId)
                .orElseThrow(() -> ApiException.notFound("live subscription for customer " + customerId));
        if (amount == null || amount.signum() <= 0) throw ApiException.badRequest("budget must be positive");
        var b = budgets.findById(customerId).orElseGet(Budget::new);
        b.customerId = customerId;
        b.amount = amount;
        b.currency = sub.currency();
        budgets.save(b);
        liveSpend.evict(customerId);
        check(customerId);
        liveSpend.evict(customerId);
        return liveSpend.estimate(customerId);
    }

    /** Async, transactional listener fed by the event publication registry (retried if it fails). */
    @ApplicationModuleListener
    void on(UsageRecorded event) {
        for (String customerId : event.customerIds()) {
            liveSpend.evict(customerId);
            if (budgets.existsById(customerId)) check(customerId);
        }
    }

    /** Fires every threshold the current estimate has reached and that was not fired yet. */
    @Transactional
    public List<Integer> check(String customerId) {
        var budget = budgets.findById(customerId).orElse(null);
        if (budget == null || subscriptions.current(customerId).isEmpty()) return List.of();
        LiveSpendView est = liveSpend.estimate(customerId);
        List<Integer> fired = new ArrayList<>();
        BigDecimal used = est.estimatedTotal().multiply(BigDecimal.valueOf(100));
        for (int t : THRESHOLDS) {
            if (used.compareTo(budget.amount.multiply(BigDecimal.valueOf(t))) < 0) continue;
            int inserted = jdbc.update("""
                    insert into budget_alert (customer_id, period_start, threshold, estimate, fired_at)
                    values (?, ?, ?, ?, ?) on conflict do nothing""",
                    customerId, Timestamp.from(est.periodStart()), t, est.estimatedTotal(), Timestamp.from(clock.instant()));
            if (inserted == 1) {
                fired.add(t);
                events.publishEvent(new UsageThresholdReached(customerId, t, budget.amount, est.estimatedTotal(),
                        est.currency(), est.periodStart(), clock.instant()));
            }
        }
        if (!fired.isEmpty()) liveSpend.evict(customerId);
        return fired;
    }
}

package com.meterflow.invoicing.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.invoicing.LiveSpendView;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.Money;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.SubscriptionService;
import com.meterflow.subscriptions.SubscriptionStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Live spend (FR7). Estimates are cached for 30 seconds (Caffeine) and evicted whenever the queue
 * worker reports new usage for the customer, so the page is never more than a minute behind.
 */
@Service
public class LiveSpendService {

    private final SubscriptionService subscriptions;
    private final CustomerService customers;
    private final PlanCatalogue catalogue;
    private final EstimateBilling estimator;
    private final BudgetRepository budgets;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    LiveSpendService(SubscriptionService subscriptions, CustomerService customers, PlanCatalogue catalogue,
                     EstimateBilling estimator, BudgetRepository budgets, JdbcTemplate jdbc, Clock clock) {
        this.subscriptions = subscriptions;
        this.customers = customers;
        this.catalogue = catalogue;
        this.estimator = estimator;
        this.budgets = budgets;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Cacheable(cacheNames = "live-spend", key = "#customerId")
    @Transactional(readOnly = true)
    public LiveSpendView estimate(String customerId) {
        var sub = subscriptions.current(customerId)
                .orElseThrow(() -> ApiException.notFound("live subscription for customer " + customerId));
        var period = new Period(sub.currentPeriodStart(), sub.currentPeriodEnd());
        if (sub.status() == SubscriptionStatus.TRIALING) {
            Money zero = Money.zero(sub.currency());
            return new LiveSpendView(customerId, sub.currency(), period.start(), period.end(), List.of(), zero.amount(),
                    zero.amount(), zero.amount(), null, null, List.of(),
                    "free trial until " + sub.trialEnd() + "; usage during the trial is not charged", clock.instant());
        }
        var computed = estimator.compute(new BillingTemplate.Request(sub, period, null, null, clock.instant()));
        var cur = sub.currency();
        BigDecimal rate = catalogue.taxRule(customers.get(customerId).taxRuleCode())
                .map(t -> t.rate()).orElse(BigDecimal.ZERO);
        Money tax = Money.zero(cur);
        for (DraftLine l : computed.lines()) tax = tax.plus(l.amount().times(rate));
        Money total = computed.subtotal().plus(tax);
        var lines = computed.lines().stream().map(l -> new LiveSpendView.Line(l.description(), l.kind().name(),
                l.metricCode(), l.quantity() == null ? null : l.quantity().stripTrailingZeros(), l.eventCount(),
                l.amount().amount())).toList();
        var budget = budgets.findById(customerId).orElse(null);
        BigDecimal pct = null;
        if (budget != null && budget.amount.signum() > 0) {
            pct = total.amount().multiply(BigDecimal.valueOf(100)).divide(budget.amount, 2, RoundingMode.HALF_UP);
        }
        List<Integer> fired = jdbc.queryForList(
                "select threshold from budget_alert where customer_id = ? and period_start = ? order by threshold",
                Integer.class, customerId, Timestamp.from(period.start()));
        return new LiveSpendView(customerId, cur, period.start(), period.end(), lines, computed.subtotal().amount(),
                tax.amount(), total.amount(), budget == null ? null : budget.amount, pct, fired, null, clock.instant());
    }

    @CacheEvict(cacheNames = "live-spend", key = "#customerId")
    public void evict(String customerId) {
    }
}

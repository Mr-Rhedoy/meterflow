package com.meterflow.subscriptions.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.catalogue.PlanVersionView;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.BillingCalendar;
import com.meterflow.shared.Period;
import com.meterflow.subscriptions.BillingSegment;
import com.meterflow.subscriptions.ChangeTiming;
import com.meterflow.subscriptions.SubscriptionService;
import com.meterflow.subscriptions.SubscriptionStatus;
import com.meterflow.subscriptions.SubscriptionView;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultSubscriptionService implements SubscriptionService {

    private static final EnumSet<SubscriptionStatus> LIVE =
            EnumSet.of(SubscriptionStatus.TRIALING, SubscriptionStatus.ACTIVE, SubscriptionStatus.PAUSED);

    private final SubscriptionRepository subscriptions;
    private final PhaseRepository phases;
    private final PauseRepository pauses;
    private final CustomerRepository customers;
    private final PlanCatalogue catalogue;
    private final Clock clock;

    DefaultSubscriptionService(SubscriptionRepository subscriptions, PhaseRepository phases, PauseRepository pauses,
                               CustomerRepository customers, PlanCatalogue catalogue, Clock clock) {
        this.subscriptions = subscriptions;
        this.phases = phases;
        this.pauses = pauses;
        this.customers = customers;
        this.catalogue = catalogue;
        this.clock = clock;
    }

    @Override
    @Transactional
    public SubscriptionView create(String customerId, UUID planVersionId, Instant startAt, boolean autoConvert) {
        if (!customers.existsById(customerId)) throw ApiException.notFound("customer " + customerId);
        if (subscriptions.findFirstByCustomerIdAndStatusIn(customerId, LIVE).isPresent()) {
            throw ApiException.conflict("customer " + customerId + " already has a live subscription");
        }
        PlanVersionView plan = catalogue.version(planVersionId);
        Instant now = clock.instant();
        Instant start = startAt == null ? now : startAt;
        var s = new SubscriptionEntity();
        s.id = UUID.randomUUID();
        s.customerId = customerId;
        s.planVersionId = plan.id();
        s.currency = plan.currency();
        s.startedAt = start;
        s.autoConvert = autoConvert;
        s.createdAt = now;
        if (plan.trialDays() > 0) {
            s.status = SubscriptionStatus.TRIALING;
            s.trialEnd = start.plus(Duration.ofDays(plan.trialDays()));
            s.anchorDay = BillingCalendar.anchorDayOf(s.trialEnd);
            s.currentPeriodStart = start;
            s.currentPeriodEnd = s.trialEnd;
            s.billingActive = false;
        } else {
            s.status = SubscriptionStatus.ACTIVE;
            s.anchorDay = BillingCalendar.anchorDayOf(start);
            s.currentPeriodStart = start;
            s.currentPeriodEnd = BillingCalendar.nextPeriodEnd(start, s.anchorDay);
            s.billingActive = true;
        }
        subscriptions.save(s);
        phases.save(PhaseEntity.of(s.id, plan.id(), start));
        return view(s);
    }

    @Override
    @Transactional
    public SubscriptionView changePlan(UUID id, UUID planVersionId, ChangeTiming timing) {
        var s = load(id);
        PlanVersionView plan = catalogue.version(planVersionId);
        if (plan.currency() != s.currency) {
            throw ApiException.badRequest("plan currency " + plan.currency() + " differs from subscription currency " + s.currency);
        }
        if (plan.id().equals(s.planVersionId) && timing == ChangeTiming.IMMEDIATE) {
            throw ApiException.conflict("subscription is already on this plan version");
        }
        s.state().changePlan(s, plan.id(), timing == null ? ChangeTiming.IMMEDIATE : timing, clock.instant(), history(s));
        return view(subscriptions.save(s));
    }

    @Override
    @Transactional
    public SubscriptionView migrate(UUID id, int version, ChangeTiming timing) {
        var s = load(id);
        String planCode = catalogue.version(s.planVersionId).planCode();
        return changePlan(id, catalogue.version(planCode, version).id(), timing);
    }

    @Override
    @Transactional
    public SubscriptionView pause(UUID id) {
        var s = load(id);
        s.state().pause(s, clock.instant(), history(s));
        return view(subscriptions.save(s));
    }

    @Override
    @Transactional
    public SubscriptionView resume(UUID id) {
        var s = load(id);
        s.state().resume(s, clock.instant(), history(s));
        return view(subscriptions.save(s));
    }

    @Override
    @Transactional
    public SubscriptionView cancel(UUID id, ChangeTiming timing) {
        var s = load(id);
        s.state().cancel(s, timing == null ? ChangeTiming.IMMEDIATE : timing, clock.instant(), history(s));
        return view(subscriptions.save(s));
    }

    @Override
    @Transactional
    public int processTrials() {
        Instant now = clock.instant();
        var due = subscriptions.findByStatusAndTrialEndLessThanEqual(SubscriptionStatus.TRIALING, now);
        for (var s : due) {
            s.state().trialEnded(s, now, history(s));
            subscriptions.save(s);
        }
        return due.size();
    }

    @Override
    @Transactional(readOnly = true)
    public SubscriptionView get(UUID id) {
        return view(load(id));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SubscriptionView> current(String customerId) {
        var live = subscriptions.findFirstByCustomerIdAndStatusIn(customerId, LIVE);
        if (live.isPresent()) return live.map(this::view);
        // a canceled subscription still awaiting its final invoice is "current" for billing purposes
        return subscriptions.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .filter(s -> s.billingActive).findFirst().map(this::view);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubscriptionView> forCustomer(String customerId) {
        return subscriptions.findByCustomerIdOrderByCreatedAtDesc(customerId).stream().map(this::view).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubscriptionView> list(SubscriptionStatus status) {
        return subscriptions.findAll(org.springframework.data.domain.Sort.by("createdAt").descending()).stream()
                .filter(s -> status == null || s.status == status).limit(1000).map(this::view).toList();
    }

    // ---------------------------------------------------------------- billing support

    @Override
    @Transactional(readOnly = true)
    public List<UUID> dueForBilling(Instant now, int partition, int gridSize, UUID afterId, int limit) {
        return subscriptions.findDue(now, partition, gridSize, afterId == null ? new UUID(0, 0) : afterId, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<BillingSegment> segments(UUID id, Period period) {
        var s = load(id);
        // fixed fees are prorated against the nominal full period, so a shortened final period pays less
        Period nominal = BillingCalendar.periodStartingAt(period.start(), s.anchorDay);
        if (nominal.end().isBefore(period.end())) nominal = period;
        var pauseList = pauses.findBySubscriptionIdOrderByStartsAtAsc(id);
        List<BillingSegment> out = new ArrayList<>();
        for (var ph : phases.findBySubscriptionIdOrderByStartsAtAsc(id)) {
            Instant phEnd = ph.endsAt == null ? Instant.MAX : ph.endsAt;
            if (!phEnd.isAfter(ph.startsAt)) continue;
            Period seg = period.intersect(new Period(ph.startsAt, phEnd));
            if (seg == null) continue;
            long active = seg.duration().getSeconds();
            for (var p : pauseList) {
                Period paused = seg.intersect(new Period(p.startsAt, p.endsAt == null ? Instant.MAX : p.endsAt));
                if (paused != null) active -= paused.duration().getSeconds();
            }
            BigDecimal fraction = BigDecimal.valueOf(Math.max(0, active))
                    .divide(BigDecimal.valueOf(nominal.duration().getSeconds()), MathContext.DECIMAL64);
            out.add(new BillingSegment(seg, ph.planVersionId, fraction.min(BigDecimal.ONE)));
        }
        return out;
    }

    @Override
    @Transactional
    public void advancePeriod(UUID id, Instant periodStart) {
        var s = load(id);
        if (!s.currentPeriodStart.equals(periodStart)) return; // already advanced: idempotent
        Instant end = s.currentPeriodEnd;
        var h = history(s);
        if (s.status == SubscriptionStatus.CANCELED) {
            s.billingActive = false;
        } else if (s.cancelAtPeriodEnd) {
            h.closePhase(end);
            if (s.status == SubscriptionStatus.PAUSED) h.closePause(end);
            s.status = SubscriptionStatus.CANCELED;
            s.endedAt = end;
            s.billingActive = false;
        } else {
            s.currentPeriodStart = end;
            s.currentPeriodEnd = BillingCalendar.nextPeriodEnd(end, s.anchorDay);
            if (s.pendingPlanVersionId != null) {
                h.closePhase(end);
                h.openPhase(s.pendingPlanVersionId, end);
                s.planVersionId = s.pendingPlanVersionId;
                s.pendingPlanVersionId = null;
            }
        }
        subscriptions.save(s);
    }

    // ---------------------------------------------------------------- helpers

    private SubscriptionEntity load(UUID id) {
        return subscriptions.findById(id).orElseThrow(() -> ApiException.notFound("subscription " + id));
    }

    private SubscriptionState.History history(SubscriptionEntity s) {
        return new SubscriptionState.History() {
            public void closePhase(Instant at) {
                phases.findBySubscriptionIdOrderByStartsAtAsc(s.id).stream().filter(p -> p.endsAt == null)
                        .forEach(p -> {
                            p.endsAt = at.isBefore(p.startsAt) ? p.startsAt : at;
                            phases.save(p);
                        });
            }

            public void openPhase(UUID plan, Instant at) {
                phases.save(PhaseEntity.of(s.id, plan, at));
            }

            public void openPause(Instant at) {
                var p = new PauseEntity();
                p.id = UUID.randomUUID();
                p.subscriptionId = s.id;
                p.startsAt = at;
                pauses.save(p);
            }

            public void closePause(Instant at) {
                pauses.findBySubscriptionIdOrderByStartsAtAsc(s.id).stream().filter(p -> p.endsAt == null)
                        .forEach(p -> {
                            p.endsAt = at;
                            pauses.save(p);
                        });
            }
        };
    }

    private SubscriptionView view(SubscriptionEntity s) {
        var ph = phases.findBySubscriptionIdOrderByStartsAtAsc(s.id).stream()
                .map(p -> new SubscriptionView.Phase(p.planVersionId, p.startsAt, p.endsAt)).toList();
        var pa = pauses.findBySubscriptionIdOrderByStartsAtAsc(s.id).stream()
                .map(p -> new SubscriptionView.Pause(p.startsAt, p.endsAt)).toList();
        return new SubscriptionView(s.id, s.customerId, s.planVersionId, s.currency, s.status, s.startedAt, s.trialEnd,
                s.autoConvert, s.currentPeriodStart, s.currentPeriodEnd, s.billingActive, s.pendingPlanVersionId,
                s.cancelAtPeriodEnd, s.endedAt, ph, pa);
    }
}

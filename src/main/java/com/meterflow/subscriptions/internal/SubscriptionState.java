package com.meterflow.subscriptions.internal;

import com.meterflow.shared.ApiException;
import com.meterflow.shared.BillingCalendar;
import com.meterflow.subscriptions.ChangeTiming;
import com.meterflow.subscriptions.SubscriptionStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * State pattern for the subscription lifecycle. Each state allows only its legal transitions;
 * everything else is rejected with 409 Conflict.
 * <pre>
 * TRIALING --trial ends, autoConvert--> ACTIVE      TRIALING --trial ends--> EXPIRED
 * ACTIVE  --pause--> PAUSED --resume--> ACTIVE
 * TRIALING | ACTIVE | PAUSED --cancel--> CANCELED
 * </pre>
 */
abstract class SubscriptionState {

    static SubscriptionState of(SubscriptionStatus status) {
        return switch (status) {
            case TRIALING -> TRIALING;
            case ACTIVE -> ACTIVE;
            case PAUSED -> PAUSED;
            case CANCELED, EXPIRED -> ENDED;
        };
    }

    /** Side effects on phases and pauses are carried out by the service through this callback. */
    interface History {
        void closePhase(Instant at);

        void openPhase(UUID planVersionId, Instant at);

        void openPause(Instant at);

        void closePause(Instant at);
    }

    void changePlan(SubscriptionEntity s, UUID planVersionId, ChangeTiming timing, Instant now, History h) {
        throw illegal(s, "change plan");
    }

    void pause(SubscriptionEntity s, Instant now, History h) {
        throw illegal(s, "pause");
    }

    void resume(SubscriptionEntity s, Instant now, History h) {
        throw illegal(s, "resume");
    }

    void cancel(SubscriptionEntity s, ChangeTiming timing, Instant now, History h) {
        throw illegal(s, "cancel");
    }

    void trialEnded(SubscriptionEntity s, Instant now, History h) {
        throw illegal(s, "end trial");
    }

    static ApiException illegal(SubscriptionEntity s, String action) {
        return ApiException.conflict("cannot " + action + " a " + s.status + " subscription");
    }

    // ------------------------------------------------------------------ shared behaviour

    static void switchPlan(SubscriptionEntity s, UUID plan, ChangeTiming timing, Instant now, History h) {
        if (timing == ChangeTiming.PERIOD_END) {
            s.pendingPlanVersionId = plan;
            return;
        }
        h.closePhase(now);
        h.openPhase(plan, now);
        s.planVersionId = plan;
        s.pendingPlanVersionId = null;
    }

    static void cancelNow(SubscriptionEntity s, ChangeTiming timing, Instant now, History h, boolean billable) {
        if (timing == ChangeTiming.PERIOD_END && billable) {
            s.cancelAtPeriodEnd = true;
            return;
        }
        h.closePhase(now);
        s.status = SubscriptionStatus.CANCELED;
        s.endedAt = now;
        s.pendingPlanVersionId = null;
        if (billable) {
            // final, shortened period is invoiced by the next billing run
            s.currentPeriodEnd = now.isBefore(s.currentPeriodStart) ? s.currentPeriodStart : now;
        } else {
            s.billingActive = false;
        }
    }

    // ------------------------------------------------------------------ states

    static final SubscriptionState TRIALING = new SubscriptionState() {
        @Override
        void changePlan(SubscriptionEntity s, UUID plan, ChangeTiming timing, Instant now, History h) {
            switchPlan(s, plan, ChangeTiming.IMMEDIATE, now, h); // nothing to prorate during a free trial
        }

        @Override
        void cancel(SubscriptionEntity s, ChangeTiming timing, Instant now, History h) {
            cancelNow(s, ChangeTiming.IMMEDIATE, now, h, false);
        }

        @Override
        void trialEnded(SubscriptionEntity s, Instant now, History h) {
            Instant end = s.trialEnd;
            if (s.autoConvert) {
                s.status = SubscriptionStatus.ACTIVE;
                s.anchorDay = BillingCalendar.anchorDayOf(end);
                s.currentPeriodStart = end;
                s.currentPeriodEnd = BillingCalendar.nextPeriodEnd(end, s.anchorDay);
                s.billingActive = true;
            } else {
                h.closePhase(end);
                s.status = SubscriptionStatus.EXPIRED;
                s.endedAt = end;
                s.billingActive = false;
            }
        }
    };

    static final SubscriptionState ACTIVE = new SubscriptionState() {
        @Override
        void changePlan(SubscriptionEntity s, UUID plan, ChangeTiming timing, Instant now, History h) {
            switchPlan(s, plan, timing, now, h);
        }

        @Override
        void pause(SubscriptionEntity s, Instant now, History h) {
            h.openPause(now);
            s.status = SubscriptionStatus.PAUSED;
        }

        @Override
        void cancel(SubscriptionEntity s, ChangeTiming timing, Instant now, History h) {
            cancelNow(s, timing, now, h, true);
        }
    };

    static final SubscriptionState PAUSED = new SubscriptionState() {
        @Override
        void changePlan(SubscriptionEntity s, UUID plan, ChangeTiming timing, Instant now, History h) {
            switchPlan(s, plan, timing, now, h);
        }

        @Override
        void resume(SubscriptionEntity s, Instant now, History h) {
            h.closePause(now);
            s.status = SubscriptionStatus.ACTIVE;
        }

        @Override
        void cancel(SubscriptionEntity s, ChangeTiming timing, Instant now, History h) {
            if (timing == ChangeTiming.IMMEDIATE) h.closePause(now);
            cancelNow(s, timing, now, h, true);
        }
    };

    static final SubscriptionState ENDED = new SubscriptionState() {
    };
}

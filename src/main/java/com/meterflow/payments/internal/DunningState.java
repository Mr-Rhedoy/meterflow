package com.meterflow.payments.internal;

import java.time.Instant;

/**
 * State pattern for dunning. Each state decides what a failed attempt, a successful payment and a
 * due timer mean. The {@link Context} gives access to charging, the retry schedule and events.
 * <pre>
 * first failure -> RETRYING (retry day 1, 3, 7) --last retry fails--> PAST_DUE --grace--> SUSPENDED
 * any state --payment succeeds--> RESOLVED (account reactivated)
 * </pre>
 */
abstract class DunningState {

    interface Context {
        /** Attempts to charge; returns true if paid. */
        boolean charge(DunningCase c, int attemptNo, Instant now);

        /** Instant of retry number {@code n} (0-based), or null if there is none. */
        Instant retryAt(DunningCase c, int n);

        Instant suspendAt(DunningCase c);

        void resolve(DunningCase c, Instant now);
    }

    static DunningState of(DunningCase.State s) {
        return switch (s) {
            case RETRYING -> RETRYING;
            case PAST_DUE -> PAST_DUE;
            case SUSPENDED -> SUSPENDED;
            case RESOLVED -> RESOLVED;
        };
    }

    /** The scheduled action for this state is due. */
    abstract void onTimer(DunningCase c, Instant now, Context ctx);

    /** Payment collected outside the schedule (manual pay, new card). */
    void onPaid(DunningCase c, Instant now, Context ctx) {
        ctx.resolve(c, now);
    }

    static final DunningState RETRYING = new DunningState() {
        @Override
        void onTimer(DunningCase c, Instant now, Context ctx) {
            int attemptNo = c.retriesDone + 1;
            if (ctx.charge(c, attemptNo, now)) {
                ctx.resolve(c, now);
                return;
            }
            c.retriesDone++;
            Instant next = ctx.retryAt(c, c.retriesDone);
            if (next != null) {
                c.nextActionAt = next;
            } else {
                c.state = DunningCase.State.PAST_DUE;
                c.nextActionAt = ctx.suspendAt(c);
            }
        }
    };

    static final DunningState PAST_DUE = new DunningState() {
        @Override
        void onTimer(DunningCase c, Instant now, Context ctx) {
            c.state = DunningCase.State.SUSPENDED;
            c.nextActionAt = null;
        }
    };

    static final DunningState SUSPENDED = new DunningState() {
        @Override
        void onTimer(DunningCase c, Instant now, Context ctx) {
            c.nextActionAt = null;
        }
    };

    static final DunningState RESOLVED = new DunningState() {
        @Override
        void onTimer(DunningCase c, Instant now, Context ctx) {
            c.nextActionAt = null;
        }

        @Override
        void onPaid(DunningCase c, Instant now, Context ctx) {
        }
    };
}

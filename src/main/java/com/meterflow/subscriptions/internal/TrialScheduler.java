package com.meterflow.subscriptions.internal;

import com.meterflow.subscriptions.SubscriptionService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Converts or expires trials automatically (FR4). */
@Component
class TrialScheduler {

    private final SubscriptionService subscriptions;

    TrialScheduler(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @Scheduled(fixedDelayString = "${meterflow.trials.check-interval:60000}")
    void run() {
        subscriptions.processTrials();
    }
}

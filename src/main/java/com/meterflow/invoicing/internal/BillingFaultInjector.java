package com.meterflow.invoicing.internal;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Test hook to simulate a crash halfway through a billing run (QA3). Disabled unless armed. Once
 * tripped, every further write fails too, so all partitions stop like a killed process.
 */
@Component
public class BillingFaultInjector {

    private final AtomicInteger remaining = new AtomicInteger(-1);
    private final AtomicBoolean tripped = new AtomicBoolean(false);

    public void failAfter(int subscriptions) {
        tripped.set(false);
        remaining.set(subscriptions);
    }

    public void disarm() {
        remaining.set(-1);
        tripped.set(false);
    }

    void tick() {
        if (tripped.get()) throw new IllegalStateException("Injected crash (billing run killed)");
        if (remaining.get() < 0) return;
        if (remaining.decrementAndGet() < 0) {
            tripped.set(true);
            throw new IllegalStateException("Injected crash (billing run killed)");
        }
    }
}

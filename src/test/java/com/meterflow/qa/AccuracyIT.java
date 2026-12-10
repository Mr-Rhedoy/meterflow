package com.meterflow.qa;

import org.junit.jupiter.api.Test;

/** QA1 at 50,000 events: runs in the normal suite. */
class AccuracyIT extends AccuracyCheck {

    @Test
    void invoicesMatchIndependentRecomputation() {
        runAccuracy(50_000);
    }
}

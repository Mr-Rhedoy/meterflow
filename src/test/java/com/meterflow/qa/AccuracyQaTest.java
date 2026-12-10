package com.meterflow.qa;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** QA1 at full size: 1,000,000 events, 3% duplicates, 2% late. Run with: mvn test -Pqa */
@Tag("qa")
class AccuracyQaTest extends AccuracyCheck {

    @Test
    void millionEventsMatchIndependentRecomputationToThePaisa() {
        runAccuracy(Integer.getInteger("qa.events", 1_000_000));
    }
}

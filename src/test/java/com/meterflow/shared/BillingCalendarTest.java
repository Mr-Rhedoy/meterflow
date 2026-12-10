package com.meterflow.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BillingCalendarTest {

    @Test
    void monthlyPeriodsKeepTheAnchorDay() {
        Instant start = Instant.parse("2026-01-15T10:00:00Z");
        assertThat(BillingCalendar.nextPeriodEnd(start, 15)).isEqualTo(Instant.parse("2026-02-15T10:00:00Z"));
    }

    @Test
    void anchorOn31stFallsBackToMonthEndAndRecovers() {
        Instant jan31 = Instant.parse("2026-01-31T00:00:00Z");
        Instant feb = BillingCalendar.nextPeriodEnd(jan31, 31);
        assertThat(feb).isEqualTo(Instant.parse("2026-02-28T00:00:00Z"));
        assertThat(BillingCalendar.nextPeriodEnd(feb, 31)).isEqualTo(Instant.parse("2026-03-31T00:00:00Z"));
    }

    @Test
    void moneyRoundsHalfUpToPaisa() {
        assertThat(Money.of("10.005", CurrencyCode.BDT).amount()).isEqualByComparingTo("10.01");
        assertThat(Money.of("10.004", CurrencyCode.BDT).amount()).isEqualByComparingTo("10.00");
        assertThat(Money.of("1", CurrencyCode.USD).times(new BigDecimal("0.333333")).amount()).isEqualByComparingTo("0.33");
    }

    @Test
    void periodFraction() {
        var whole = new Period(Instant.parse("2026-04-01T00:00:00Z"), Instant.parse("2026-05-01T00:00:00Z"));
        var half = new Period(Instant.parse("2026-04-01T00:00:00Z"), Instant.parse("2026-04-16T00:00:00Z"));
        assertThat(half.fractionOf(whole)).isEqualByComparingTo("0.5");
    }
}

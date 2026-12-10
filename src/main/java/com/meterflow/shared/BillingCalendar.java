package com.meterflow.shared;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * Monthly billing periods anchored on a day of the month (each customer's billing date).
 * An anchor of 29-31 falls back to the month's last day in shorter months. All in UTC.
 */
public final class BillingCalendar {

    private BillingCalendar() {
    }

    public static Instant nextPeriodEnd(Instant periodStart, int anchorDay) {
        ZonedDateTime start = periodStart.atZone(ZoneOffset.UTC);
        LocalDate nextMonth = start.toLocalDate().withDayOfMonth(1).plusMonths(1);
        int day = Math.min(anchorDay, nextMonth.lengthOfMonth());
        return nextMonth.withDayOfMonth(day).atTime(start.toLocalTime()).toInstant(ZoneOffset.UTC);
    }

    public static Period periodStartingAt(Instant start, int anchorDay) {
        return new Period(start, nextPeriodEnd(start, anchorDay));
    }

    public static int anchorDayOf(Instant t) {
        return t.atZone(ZoneOffset.UTC).getDayOfMonth();
    }
}

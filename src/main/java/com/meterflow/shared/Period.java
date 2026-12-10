package com.meterflow.shared;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;

/** Half-open time interval [start, end). */
public record Period(Instant start, Instant end) {

    public Period {
        if (!end.isAfter(start) && !end.equals(start)) {
            throw new IllegalArgumentException("Period end " + end + " before start " + start);
        }
    }

    public boolean contains(Instant t) {
        return !t.isBefore(start) && t.isBefore(end);
    }

    public boolean isEmpty() {
        return start.equals(end);
    }

    public Duration duration() {
        return Duration.between(start, end);
    }

    public Period intersect(Period other) {
        Instant s = start.isAfter(other.start) ? start : other.start;
        Instant e = end.isBefore(other.end) ? end : other.end;
        return e.isAfter(s) ? new Period(s, e) : null;
    }

    /** Share of {@code whole} covered by this period, exact to 10 significant digits. */
    public BigDecimal fractionOf(Period whole) {
        long w = whole.duration().getSeconds();
        if (w == 0) return BigDecimal.ZERO;
        return BigDecimal.valueOf(duration().getSeconds()).divide(BigDecimal.valueOf(w), MathContext.DECIMAL64);
    }
}

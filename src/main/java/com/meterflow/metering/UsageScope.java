package com.meterflow.metering;

import java.time.Instant;
import java.util.UUID;

/**
 * Which events of a customer an aggregation looks at, inside [from, to) of occurrence time.
 * <ul>
 *   <li>ALL - every event that is not excluded (live estimates, simulator)</li>
 *   <li>ON_INVOICE - events claimed by {@code invoiceId} and charged (BILLED or ADJUSTMENT)</li>
 *   <li>CHARGED - events charged on any invoice</li>
 *   <li>CHARGED_BEFORE - events charged on any invoice other than {@code invoiceId}</li>
 *   <li>PENDING_LATE - not yet claimed, received at or before {@code receivedBefore} (late events awaiting adjustment)</li>
 *   <li>CHARGED_OR_PENDING - CHARGED plus PENDING_LATE (what the next adjustment will be based on)</li>
 * </ul>
 */
public record UsageScope(String customerId, Instant from, Instant to, Mode mode, UUID invoiceId, Instant receivedBefore) {

    public enum Mode { ALL, ON_INVOICE, CHARGED, CHARGED_BEFORE, PENDING_LATE, CHARGED_OR_PENDING }

    public UsageScope(String customerId, Instant from, Instant to, Mode mode, UUID invoiceId) {
        this(customerId, from, to, mode, invoiceId, null);
    }

    public static UsageScope pendingLate(String customerId, Instant from, Instant to, Instant receivedBefore) {
        return new UsageScope(customerId, from, to, Mode.PENDING_LATE, null, receivedBefore);
    }

    public static UsageScope chargedOrPending(String customerId, Instant from, Instant to, Instant receivedBefore) {
        return new UsageScope(customerId, from, to, Mode.CHARGED_OR_PENDING, null, receivedBefore);
    }

    public static UsageScope all(String customerId, Instant from, Instant to) {
        return new UsageScope(customerId, from, to, Mode.ALL, null);
    }

    public static UsageScope onInvoice(String customerId, Instant from, Instant to, UUID invoiceId) {
        return new UsageScope(customerId, from, to, Mode.ON_INVOICE, invoiceId);
    }

    public static UsageScope charged(String customerId, Instant from, Instant to) {
        return new UsageScope(customerId, from, to, Mode.CHARGED, null);
    }

    public static UsageScope chargedBefore(String customerId, Instant from, Instant to, UUID invoiceId) {
        return new UsageScope(customerId, from, to, Mode.CHARGED_BEFORE, invoiceId);
    }
}

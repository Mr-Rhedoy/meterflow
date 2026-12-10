package com.meterflow.subscriptions;

import com.meterflow.shared.Period;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Part of a billing period during which one plan version applied. Usage in {@code period} is priced
 * with that version; fixed charges are multiplied by {@code fixedFraction} (time on the plan, minus
 * paused time, over the whole period).
 */
public record BillingSegment(Period period, UUID planVersionId, BigDecimal fixedFraction) {
}

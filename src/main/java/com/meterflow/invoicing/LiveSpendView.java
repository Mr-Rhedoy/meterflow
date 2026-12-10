package com.meterflow.invoicing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Current-period usage and estimated charges for one customer (FR7). */
public record LiveSpendView(String customerId, CurrencyCode currency, Instant periodStart, Instant periodEnd,
                            List<Line> lines, BigDecimal subtotal, BigDecimal estimatedTax, BigDecimal estimatedTotal,
                            BigDecimal budget, BigDecimal budgetUsedPercent, List<Integer> alertsFired,
                            String note, Instant computedAt) {

    public record Line(String description, String kind, String metric, BigDecimal quantity, Long eventCount,
                       BigDecimal amount) {
    }
}

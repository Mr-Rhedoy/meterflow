package com.meterflow.catalogue.pricing;

import java.math.BigDecimal;

/** One explainable step of a price calculation, e.g. "tier 2: 40,000 units x 0.03". */
public record CalcStep(String description, BigDecimal units, BigDecimal unitPrice, BigDecimal amount) {
}

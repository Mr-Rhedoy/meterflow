package com.meterflow.catalogue.pricing;

import java.math.BigDecimal;

public record Usage(BigDecimal quantity, long eventCount) {
    public static final Usage NONE = new Usage(BigDecimal.ZERO, 0);
}

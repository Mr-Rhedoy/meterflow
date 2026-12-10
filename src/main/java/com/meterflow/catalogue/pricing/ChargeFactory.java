package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;

/**
 * Extension point: one Spring bean per charge type. The {@link PricingEngine} discovers all of them,
 * so a new charge type ships as one new class without touching existing ones.
 */
public interface ChargeFactory {

    /** The value of "type" in plan JSON, e.g. "graduated". */
    String type();

    Charge create(ChargeSpec spec, CurrencyCode currency);
}

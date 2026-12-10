package com.meterflow.catalogue.pricing;

import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;

/** What a charge may ask while pricing: usage of a metric, and the share of the period to charge fixed fees for. */
public interface PricingContext {

    CurrencyCode currency();

    Usage usage(String metricCode);

    /** 1 for a full period; less when prorated (mid-cycle plan change, pause, cancellation). */
    BigDecimal fixedFraction();
}

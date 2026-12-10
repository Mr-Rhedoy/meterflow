package com.meterflow.catalogue.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;

/** Strategy interface implemented by every charge type, and by composites of charges. */
public interface Charge {

    String name();

    String type();

    ChargeKind kind();

    /** The metric this charge reads, if any. */
    Optional<String> metric();

    /** The configuration this charge was built from, shown on invoice lines as the price rule. */
    JsonNode rule();

    ChargeResult price(PricingContext context);
}

/**
 * Pricing engine. Strategy: every charge type implements {@link com.meterflow.catalogue.pricing.Charge}.
 * Composite: a plan is a {@link com.meterflow.catalogue.pricing.CompositeCharge} of charges.
 * Decorators add free allowances and minimum commitments to any charge.
 * New charge types are added by writing a new class with a {@link com.meterflow.catalogue.pricing.ChargeFactory}
 * bean; no existing pricing class changes (QA4).
 */
@org.springframework.modulith.NamedInterface("pricing")
package com.meterflow.catalogue.pricing;

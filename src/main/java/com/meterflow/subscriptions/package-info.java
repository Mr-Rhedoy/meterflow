/**
 * Subscriptions: customers and their subscriptions. A subscription's lifecycle (trialing, active,
 * paused, canceled, expired) is modelled with the State pattern; plan history is kept as phases so
 * any past period can be re-segmented for proration, adjustments and simulation.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Subscriptions")
package com.meterflow.subscriptions;

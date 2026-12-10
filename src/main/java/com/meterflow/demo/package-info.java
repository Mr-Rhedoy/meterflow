/**
 * Demo support (profile "demo"): seeds metrics, plans, tax rules, customers and usage, and offers a
 * local webhook receiver that verifies signatures. Not part of the billing engine.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Demo")
package com.meterflow.demo;

/**
 * Payments: charges finalised invoices through a mock provider and runs dunning (retries on days
 * 1, 3 and 7, then past due, then suspended; reactivated as soon as a payment succeeds). Dunning is
 * modelled with the State pattern.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Payments")
package com.meterflow.payments;

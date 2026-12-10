/**
 * Reporting: a read-only model for the admin dashboard (counts, revenue, queue depth, dunning and
 * webhook health). It only reads; every write still goes through the owning module's API.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Reporting")
package com.meterflow.reporting;

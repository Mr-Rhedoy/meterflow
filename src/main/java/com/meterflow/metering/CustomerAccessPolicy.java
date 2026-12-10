package com.meterflow.metering;

import java.util.Collection;
import java.util.Map;

/**
 * SPI other modules implement to veto events for some customers (unknown customer, suspended
 * account). Keeps metering free of dependencies on subscriptions or payments.
 */
public interface CustomerAccessPolicy {

    /** @return customer id to rejection reason, for the customers that may not send usage. */
    Map<String, String> rejectedCustomers(Collection<String> customerIds);
}

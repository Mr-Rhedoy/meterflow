package com.meterflow.payments;

public interface AccountStandingApi {
    AccountStatus status(String customerId);
}

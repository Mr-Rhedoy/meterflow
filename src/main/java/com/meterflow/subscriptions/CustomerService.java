package com.meterflow.subscriptions;

import java.util.List;

public interface CustomerService {

    CustomerView create(String id, String name, String email, String taxRuleCode);

    CustomerView get(String id);

    List<CustomerView> list();

    CustomerView setTaxRule(String id, String taxRuleCode);
}

package com.meterflow.subscriptions.internal;

import com.meterflow.catalogue.PlanCatalogue;
import com.meterflow.metering.CustomerAccessPolicy;
import com.meterflow.shared.ApiException;
import com.meterflow.subscriptions.CustomerService;
import com.meterflow.subscriptions.CustomerView;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Customer registry; also vetoes usage events for unknown customers (metering SPI). */
@Service
class DefaultCustomerService implements CustomerService, CustomerAccessPolicy {

    private final CustomerRepository customers;
    private final PlanCatalogue catalogue;
    private final Clock clock;
    private final Set<String> known = ConcurrentHashMap.newKeySet();

    DefaultCustomerService(CustomerRepository customers, PlanCatalogue catalogue, Clock clock) {
        this.customers = customers;
        this.catalogue = catalogue;
        this.clock = clock;
    }

    @Override
    @Transactional
    public CustomerView create(String id, String name, String email, String taxRuleCode) {
        if (id == null || !id.matches("[a-zA-Z0-9_.:-]{1,100}")) throw ApiException.badRequest("invalid customer id");
        if (customers.existsById(id)) throw ApiException.conflict("customer " + id + " already exists");
        checkTaxRule(taxRuleCode);
        var c = new CustomerEntity();
        c.id = id;
        c.name = name == null ? id : name;
        c.email = email;
        c.taxRuleCode = taxRuleCode;
        c.createdAt = clock.instant();
        customers.save(c);
        return view(c);
    }

    @Override
    @Transactional(readOnly = true)
    public CustomerView get(String id) {
        return customers.findById(id).map(DefaultCustomerService::view)
                .orElseThrow(() -> ApiException.notFound("customer " + id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CustomerView> list() {
        return customers.findAll().stream().map(DefaultCustomerService::view).toList();
    }

    @Override
    @Transactional
    public CustomerView setTaxRule(String id, String taxRuleCode) {
        checkTaxRule(taxRuleCode);
        var c = customers.findById(id).orElseThrow(() -> ApiException.notFound("customer " + id));
        c.taxRuleCode = taxRuleCode;
        return view(customers.save(c));
    }

    @Override
    public Map<String, String> rejectedCustomers(Collection<String> ids) {
        var unknown = ids.stream().filter(id -> !known.contains(id)).toList();
        if (unknown.isEmpty()) return Map.of();
        known.addAll(customers.findExistingIds(unknown));
        Map<String, String> out = new HashMap<>();
        for (String id : unknown) if (!known.contains(id)) out.put(id, "unknown customer " + id);
        return out;
    }

    private void checkTaxRule(String code) {
        if (code != null && catalogue.taxRule(code).isEmpty()) throw ApiException.badRequest("unknown tax rule " + code);
    }

    private static CustomerView view(CustomerEntity c) {
        return new CustomerView(c.id, c.name, c.email, c.taxRuleCode, c.createdAt);
    }
}

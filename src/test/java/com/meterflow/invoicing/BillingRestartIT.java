package com.meterflow.invoicing;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.invoicing.internal.BillingFaultInjector;
import com.meterflow.metering.UsageEventInput;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** QA3 (small scale, runs in the normal suite): a run killed halfway restarts without duplicates. */
class BillingRestartIT extends IntegrationTest {

    @Autowired BillingFaultInjector faults;

    @AfterEach
    void disarm() {
        faults.disarm();
    }

    @Test
    void killedRunRestartsAndCompletesWithoutDuplicateInvoices() {
        standardMetrics();
        var p = plan("p", CurrencyCode.BDT, 0, """
                {"charges":[{"type":"flat_fee","amount":"100"},{"type":"per_unit","metric":"api_calls","unitPrice":"0.5"}]}""");
        int customers = 400;
        List<UsageEventInput> events = new ArrayList<>();
        for (int i = 0; i < customers; i++) {
            customerOn("cust-" + i, p, day(3, 1), null);
        }
        clock.set(day(3, 20));
        for (int i = 0; i < customers; i++) {
            for (int e = 0; e < 5; e++) events.add(event("cust-" + i, "api_calls", "2", day(3, 2 + e)));
        }
        ingest(events);

        faults.failAfter(150);
        var failed = runBilling(day(4, 1));
        assertThat(failed.status()).isEqualTo("FAILED");
        long afterCrash = count("select count(*) from invoice");
        assertThat(afterCrash).isLessThan(customers);

        faults.disarm();
        var restarted = runBilling(day(4, 1));
        assertThat(restarted.status()).isEqualTo("COMPLETED");
        assertThat(restarted.restarted()).isTrue();
        assertThat(restarted.jobExecutionId()).isNotEqualTo(failed.jobExecutionId());

        assertThat(count("select count(*) from invoice")).isEqualTo(customers);
        assertThat(count("select count(*) from (select subscription_id from invoice group by subscription_id, period_start having count(*) > 1) d"))
                .isZero();
        assertThat(count("select count(*) from invoice where status = 'DRAFT'")).isZero();
        assertThat(count("select count(*) from usage_event where invoice_id is null")).isZero();
        assertThat(count("select count(distinct invoice_id) from usage_event")).isEqualTo(customers);
        // every invoice: 100 + 5 events x 2 x 0.5
        assertThat(count("select count(*) from invoice where total <> 105.00")).isZero();
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }
}

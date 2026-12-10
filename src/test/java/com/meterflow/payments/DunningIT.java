package com.meterflow.payments;

import static org.assertj.core.api.Assertions.assertThat;

import com.meterflow.invoicing.InvoiceStatus;
import com.meterflow.notifications.internal.NotificationService;
import com.meterflow.payments.internal.PaymentService;
import com.meterflow.shared.CurrencyCode;
import com.meterflow.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class DunningIT extends IntegrationTest {

    @Autowired PaymentService payments;
    @Autowired NotificationService notifications;

    @BeforeEach
    void setUp() {
        standardMetrics();
        var p = plan("p", CurrencyCode.BDT, 0, """
                {"charges":[{"type":"flat_fee","amount":"1000"}]}""");
        customerOn("c1", p, day(3, 1), null);
    }

    private void at(java.time.Instant t) {
        clock.set(t);
        payments.processDue();
        awaitEvents();
    }

    @Test
    void retriesOnDays1_3_7ThenPastDueThenSuspendedAndReactivatesOnPayment() {
        payments.setPaymentMethod("c1", "tok_fail");
        var close = day(4, 1);
        runBilling(close);
        var invoice = invoicesOf("c1").get(0);
        assertThat(payments.status("c1")).isEqualTo(AccountStatus.DUNNING);

        at(close.plus(Duration.ofHours(23)));                  // not yet day 1
        assertThat(attempts()).isEqualTo(1);
        at(close.plus(Duration.ofDays(1)));
        assertThat(attempts()).isEqualTo(2);
        at(close.plus(Duration.ofDays(2)));
        assertThat(attempts()).isEqualTo(2);
        at(close.plus(Duration.ofDays(3)));
        assertThat(attempts()).isEqualTo(3);
        assertThat(payments.status("c1")).isEqualTo(AccountStatus.DUNNING);
        at(close.plus(Duration.ofDays(7)));
        assertThat(attempts()).isEqualTo(4);
        assertThat(payments.status("c1")).isEqualTo(AccountStatus.PAST_DUE);
        at(close.plus(Duration.ofDays(14)));
        assertThat(payments.status("c1")).isEqualTo(AccountStatus.SUSPENDED);

        // suspended accounts cannot send usage
        var rejected = ingestion.ingest(List.of(event("c1", "api_calls", "1", clock.instant())));
        assertThat(rejected.rejected()).singleElement().extracting(r -> r.reason()).isEqualTo("account suspended for non-payment");

        payments.setPaymentMethod("c1", "tok_ok");
        awaitEvents();
        assertThat(payments.status("c1")).isEqualTo(AccountStatus.ACTIVE);
        assertThat(invoices.get(invoice.id()).status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(ingestion.ingest(List.of(event("c1", "api_calls", "1", clock.instant()))).accepted()).isEqualTo(1);

        // one notification per step (listeners run asynchronously, so order within one step may vary)
        assertThat(notifications.forCustomer("c1")).extracting(n -> n.get("type")).containsExactlyInAnyOrder(
                "invoice.finalised", "payment.failed", "account.dunning", "payment.failed", "payment.failed",
                "payment.failed", "account.past_due", "account.suspended", "payment.succeeded", "account.active");
    }

    @Test
    void successfulFirstChargePaysTheInvoice() {
        payments.setPaymentMethod("c1", "tok_ok");
        runBilling(day(4, 1));
        assertThat(invoicesOf("c1").get(0).status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(payments.status("c1")).isEqualTo(AccountStatus.ACTIVE);
    }

    private long attempts() {
        return jdbc.queryForObject("select count(*) from payment_attempt where customer_id = 'c1'", Long.class);
    }
}

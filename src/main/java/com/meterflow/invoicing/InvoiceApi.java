package com.meterflow.invoicing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Public invoice API used by REST controllers, payments and notifications. */
public interface InvoiceApi {

    InvoiceView get(UUID invoiceId);

    List<InvoiceView> forCustomer(String customerId);

    InvoiceView finalise(UUID invoiceId);

    /** Records a successful payment of the invoice's amount due. */
    InvoiceView markPaid(UUID invoiceId, Instant at);
}

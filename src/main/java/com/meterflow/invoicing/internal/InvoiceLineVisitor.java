package com.meterflow.invoicing.internal;

/**
 * Visitor over invoice line kinds. Used for tax calculation and for rendering (text, HTML) so new
 * operations on invoices do not require changing the line classes.
 */
public interface InvoiceLineVisitor<R> {
    R visitFixed(InvoiceLine line);

    R visitUsage(InvoiceLine line);

    R visitAdjustment(InvoiceLine line);

    R visitMinimum(InvoiceLine line);

    R visitInfo(InvoiceLine line);
}

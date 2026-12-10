package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.InvoiceView;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.util.HtmlUtils;

/** Rendering visitors: the same line kinds rendered as plain text or as an HTML table. */
final class InvoiceRenderers {

    private InvoiceRenderers() {
    }

    static String qty(InvoiceLine l) {
        return l.quantity == null ? "" : l.quantity.stripTrailingZeros().toPlainString()
                + (l.eventCount == null ? "" : " (" + l.eventCount + " events)");
    }

    static final class Text implements InvoiceLineVisitor<String> {
        private String row(String tag, InvoiceLine l) {
            return String.format("%-4s %-60s %24s %14s %10s%n", tag, trim(l.description, 60), qty(l),
                    l.amount.toPlainString(), l.taxAmount.toPlainString());
        }

        private static String trim(String s, int n) {
            return s.length() <= n ? s : s.substring(0, n - 1) + "~";
        }

        public String visitFixed(InvoiceLine l) {
            return row("FIX", l);
        }

        public String visitUsage(InvoiceLine l) {
            return row("USE", l);
        }

        public String visitAdjustment(InvoiceLine l) {
            return row("ADJ", l);
        }

        public String visitMinimum(InvoiceLine l) {
            return row("MIN", l);
        }

        public String visitInfo(InvoiceLine l) {
            return row("i", l);
        }

        String render(InvoiceView inv, List<InvoiceLine> lines) {
            var sb = new StringBuilder();
            sb.append("MeterFlow invoice ").append(inv.number() == null ? "(draft)" : inv.number()).append('\n');
            sb.append("Customer: ").append(inv.customerId()).append("   Period: ").append(inv.periodStart())
                    .append(" - ").append(inv.periodEnd()).append("   Currency: ").append(inv.currency()).append("\n\n");
            sb.append(String.format("%-4s %-60s %24s %14s %10s%n", "", "Description", "Quantity", "Amount", "Tax"));
            for (var l : lines) sb.append(l.accept(this));
            sb.append('\n').append(total("Subtotal", inv.subtotal())).append(total("Tax (" + taxLabel(inv) + ")", inv.taxTotal()))
                    .append(total("Total", inv.total())).append(total("Prepaid credits", inv.creditsApplied().negate()))
                    .append(total("Credit notes", inv.creditNotesTotal().negate())).append(total("Amount due", inv.amountDue()));
            return sb.toString();
        }

        private static String total(String label, BigDecimal v) {
            return String.format("%90s %14s%n", label, v.toPlainString());
        }
    }

    static final class Html implements InvoiceLineVisitor<String> {
        private String row(String css, InvoiceLine l) {
            return "<tr class='" + css + "'><td>" + HtmlUtils.htmlEscape(l.description) + "</td><td class='n'>"
                    + HtmlUtils.htmlEscape(qty(l)) + "</td><td class='n'>" + l.amount.toPlainString()
                    + "</td><td class='n'>" + l.taxAmount.toPlainString() + "</td></tr>\n";
        }

        public String visitFixed(InvoiceLine l) {
            return row("fixed", l);
        }

        public String visitUsage(InvoiceLine l) {
            return row("usage", l);
        }

        public String visitAdjustment(InvoiceLine l) {
            return row("adjustment", l);
        }

        public String visitMinimum(InvoiceLine l) {
            return row("minimum", l);
        }

        public String visitInfo(InvoiceLine l) {
            return row("info", l);
        }

        String render(InvoiceView inv, List<InvoiceLine> lines) {
            var sb = new StringBuilder("<!DOCTYPE html><html><head><meta charset='utf-8'><title>Invoice ")
                    .append(inv.number() == null ? "draft" : inv.number()).append("</title><style>")
                    .append("body{font-family:system-ui,sans-serif;margin:2rem;color:#1f2937}table{border-collapse:collapse;width:100%}")
                    .append("td,th{padding:.45rem .6rem;border-bottom:1px solid #e5e7eb;text-align:left}.n{text-align:right}")
                    .append("tr.adjustment td{color:#92400e}tr.minimum td{color:#1d4ed8}tfoot td{font-weight:600}</style></head><body>")
                    .append("<h1>Invoice ").append(inv.number() == null ? "(draft)" : inv.number()).append("</h1>")
                    .append("<p>Customer <b>").append(HtmlUtils.htmlEscape(inv.customerId())).append("</b> &middot; Period ")
                    .append(inv.periodStart()).append(" &ndash; ").append(inv.periodEnd()).append(" &middot; ")
                    .append(inv.currency()).append(" &middot; ").append(inv.status()).append("</p>")
                    .append("<table><thead><tr><th>Description</th><th class='n'>Quantity</th><th class='n'>Amount</th><th class='n'>Tax</th></tr></thead><tbody>");
            for (var l : lines) sb.append(l.accept(this));
            sb.append("</tbody><tfoot>")
                    .append(foot("Subtotal", inv.subtotal())).append(foot("Tax (" + taxLabel(inv) + ")", inv.taxTotal()))
                    .append(foot("Total", inv.total())).append(foot("Prepaid credits", inv.creditsApplied().negate()))
                    .append(foot("Credit notes", inv.creditNotesTotal().negate())).append(foot("Amount due", inv.amountDue()))
                    .append("</tfoot></table></body></html>");
            return sb.toString();
        }

        private static String foot(String label, BigDecimal v) {
            return "<tr><td colspan='2'></td><td class='n'>" + HtmlUtils.htmlEscape(label) + "</td><td class='n'>"
                    + v.toPlainString() + "</td></tr>";
        }
    }

    static String taxLabel(InvoiceView inv) {
        return inv.taxRuleCode() == null ? "none"
                : inv.taxRuleName() + " " + inv.taxRate().multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
    }
}

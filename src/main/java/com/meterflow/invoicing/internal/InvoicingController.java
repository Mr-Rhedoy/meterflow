package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.BillingRunResult;
import com.meterflow.invoicing.InvoiceView;
import com.meterflow.invoicing.LiveSpendView;
import com.meterflow.shared.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class InvoicingController {

    private final BillingService billing;
    private final BillingRunService runs;
    private final TraceService trace;
    private final CreditService credits;
    private final LiveSpendService liveSpend;
    private final BudgetService budgets;
    private final SimulatorService simulator;

    InvoicingController(BillingService billing, BillingRunService runs, TraceService trace, CreditService credits,
                        LiveSpendService liveSpend, BudgetService budgets, SimulatorService simulator) {
        this.billing = billing;
        this.runs = runs;
        this.trace = trace;
        this.credits = credits;
        this.liveSpend = liveSpend;
        this.budgets = budgets;
        this.simulator = simulator;
    }

    record RunRequest(Instant runAt) {
    }

    record CreditNoteRequest(BigDecimal amount, String reason) {
    }

    record TopUpRequest(CurrencyCode currency, BigDecimal amount, String reason) {
    }

    record BudgetRequest(BigDecimal amount) {
    }

    /** FR5: run billing for every subscription whose period ended at or before runAt (default now). */
    @PostMapping("/billing-runs")
    BillingRunResult run(@RequestBody(required = false) RunRequest r) {
        return r == null || r.runAt() == null ? runs.runNow() : runs.run(r.runAt());
    }

    @GetMapping("/invoices")
    List<InvoiceView> invoices(@RequestParam(required = false) String customerId,
                               @RequestParam(required = false) com.meterflow.invoicing.InvoiceStatus status,
                               @RequestParam(defaultValue = "false") boolean withLines) {
        return withLines && customerId != null ? billing.forCustomer(customerId) : billing.list(customerId, status);
    }

    @GetMapping("/billing-runs")
    List<BillingRunResult> runs() {
        return runs.history();
    }

    @GetMapping("/invoices/{id}")
    InvoiceView invoice(@PathVariable UUID id) {
        return billing.get(id);
    }

    @PostMapping("/invoices/{id}/finalise")
    InvoiceView finalise(@PathVariable UUID id) {
        return billing.finalise(id);
    }

    /** QA5: one call traces a line back to its events, metric, price rule and tax rule. */
    @GetMapping("/invoices/{id}/lines/{lineId}/trace")
    Map<String, Object> trace(@PathVariable UUID id, @PathVariable UUID lineId) {
        return trace.trace(id, lineId);
    }

    @GetMapping(value = "/invoices/{id}/render", produces = MediaType.TEXT_PLAIN_VALUE)
    String renderText(@PathVariable UUID id) {
        return new InvoiceRenderers.Text().render(billing.get(id), billing.linesOf(id));
    }

    @GetMapping(value = "/invoices/{id}/html", produces = MediaType.TEXT_HTML_VALUE)
    String renderHtml(@PathVariable UUID id) {
        return new InvoiceRenderers.Html().render(billing.get(id), billing.linesOf(id));
    }

    @PostMapping("/invoices/{id}/credit-notes")
    CreditService.CreditNoteView creditNote(@PathVariable UUID id, @RequestBody CreditNoteRequest r) {
        return credits.issueCreditNote(id, r.amount(), r.reason());
    }

    @GetMapping("/invoices/{id}/credit-notes")
    List<CreditService.CreditNoteView> creditNotes(@PathVariable UUID id) {
        return credits.creditNotes(id);
    }

    @PostMapping("/customers/{id}/credits")
    CreditService.Balance topUp(@PathVariable String id, @RequestBody TopUpRequest r) {
        return credits.topUp(id, r.currency(), r.amount(), r.reason());
    }

    @GetMapping("/customers/{id}/credits")
    Map<String, Object> creditBalance(@PathVariable String id, @RequestParam(defaultValue = "BDT") CurrencyCode currency) {
        return Map.of("balance", credits.balance(id, currency), "ledger", credits.ledger(id));
    }

    /** FR7: current-period usage and estimated charges (cached, at most ~30 s old). */
    @GetMapping("/customers/{id}/live-spend")
    LiveSpendView liveSpend(@PathVariable String id) {
        return liveSpend.estimate(id);
    }

    @PutMapping("/customers/{id}/budget")
    LiveSpendView budget(@PathVariable String id, @RequestBody BudgetRequest r) {
        return budgets.setBudget(id, r.amount());
    }

    /** FR10: last month's invoice re-priced under any plan version. */
    @GetMapping("/simulator")
    Map<String, Object> simulate(@RequestParam String customerId, @RequestParam String planCode,
                                 @RequestParam(required = false) Integer version,
                                 @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
        return simulator.simulate(customerId, planCode, version, from, to);
    }
}

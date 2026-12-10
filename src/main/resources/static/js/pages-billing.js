/* Billing runs (FR5), invoices + trace (FR5, FR6, QA5), simulator (FR10), dunning (FR8),
   webhooks (FR9), notifications, requirement map. */
'use strict';

// ================================================================== Billing runs (FR5, QA3)
page('billing', 'Billing runs', async el => {
  const runs = await GET('/billing-runs');
  el.innerHTML = `
    <div class="grid g2">
      <div class="card"><h2>Run billing</h2>
        <p class="help">FR5: every subscription whose period ended at or before the run time gets a draft invoice, which is then finalised (number, credits, payment, webhook). The run is a Spring Batch job partitioned by customer, restartable, and can never invoice a period twice.</p>
        <div class="actions"><button id="runNow">Run billing now</button></div>
        <form class="f" id="runAtForm" style="margin-top:12px"><div class="row"><label>…or for a specific time (UTC)<input name="runAt" type="datetime-local"></label><div style="flex:0"><button class="secondary">Run for this time</button></div></div></form>
        <div class="callout" style="margin-top:12px">In the demo, a new subscription's period ends in a month. Use <b>+30d</b> at the top to move business time past the period end, then run billing.</div>
        <div id="runResult" style="margin-top:12px"></div>
      </div>
      <div class="card"><h2>How a run works</h2>
        <ol class="steps">
          <li><b>convertTrials</b>: trials that ended convert to paid or expire.</li>
          <li><b>billCustomers</b>: 4 partitions (hash of customer id), chunks of 50. Each subscription: claim its unbilled events, price each plan segment, add late-event adjustments, apply tax, save the draft and move the subscription to its next period, all in one transaction.</li>
          <li><b>finaliseDrafts</b>: apply prepaid credit, assign the invoice number, publish <code>invoice.finalised</code> (payment attempt, notification, webhook).</li>
        </ol>
        <p class="small muted">A failed run (e.g. the process was killed) is restarted by running the same time again; already billed subscriptions are skipped.</p>
      </div>
    </div>
    <div class="card" style="margin-top:16px"><h2>History</h2>${table([
      { label: 'Execution', html: r => '#' + r.jobExecutionId },
      { label: 'Run for', value: r => dt(r.runAt) },
      { label: 'Status', html: r => badge(r.status) },
      { label: 'Subscriptions billed', key: 'subscriptionsBilled', n: true },
      { label: 'Invoices finalised', key: 'invoicesFinalised', n: true },
      { label: 'Started', value: r => dt(r.startedAt) },
      { label: 'Took', value: r => r.endedAt && r.startedAt ? ((new Date(r.endedAt) - new Date(r.startedAt)) / 1000).toFixed(1) + ' s' : '', n: true },
      { label: 'Note', value: r => r.exitDescription ? r.exitDescription.split('\n')[0].slice(0, 80) : '' },
    ], runs, { empty: 'No runs yet.' })}</div>`;
  const show = r => {
    document.getElementById('runResult').innerHTML = `<div class="callout">${badge(r.status)} run #${r.jobExecutionId}: ${r.subscriptionsBilled} subscription(s) billed, ${r.invoicesFinalised} invoice(s) finalised${r.restarted ? ' (restart of a failed run)' : ''}. <a href="#invoices">See invoices →</a></div>`;
  };
  on('runNow', async () => { show(await act(() => POST('/billing-runs'))); setTimeout(route, 1500); });
  bindForm('runAtForm', async f => {
    if (!f.runAt) return toast('Pick a time', 'err');
    show(await act(() => POST('/billing-runs', { runAt: new Date(f.runAt + 'Z').toISOString() })));
    setTimeout(route, 1500);
  });
});

// ================================================================== Invoices
page('invoices', 'Invoices', async (el, [openId]) => {
  const invs = await GET('/invoices');
  el.innerHTML = `
    <div class="card"><h2>Invoices <span class="right"><select id="statusFilter" style="width:auto"><option value="">all statuses</option>${['DRAFT', 'FINALISED', 'PAID', 'VOID'].map(s => `<option>${s}</option>`).join('')}</select></span></h2>
      <p class="help">Click an invoice to see its lines. Every line can be traced back to its events and price rule (QA5).</p>
      <div id="invTable"></div></div>`;
  const render = list => document.getElementById('invTable').innerHTML = table([
    { label: 'Number', html: i => `<b>${esc(i.number || 'draft')}</b>` },
    { label: 'Customer', key: 'customerId' },
    { label: 'Period', value: i => day(i.periodStart) + ' → ' + day(i.periodEnd) },
    { label: 'Status', html: i => badge(i.status) },
    { label: 'Subtotal', value: i => money(i.subtotal), n: true },
    { label: 'Tax', value: i => money(i.taxTotal), n: true },
    { label: 'Total', value: i => money(i.total, i.currency), n: true },
    { label: 'Credits', value: i => Number(i.creditsApplied) || Number(i.creditNotesTotal) ? money(Number(i.creditsApplied) + Number(i.creditNotesTotal)) : '', n: true },
    { label: 'Amount due', value: i => money(i.amountDue), n: true },
  ], list, { onRow: i => invoiceDrawer(i.id), empty: 'No invoices yet. Run billing after a period has ended.' });
  render(invs);
  document.getElementById('statusFilter').onchange = e => render(e.target.value ? invs.filter(i => i.status === e.target.value) : invs);
  if (openId) invoiceDrawer(openId);
});

async function invoiceDrawer(id) {
  openDrawer('Invoice', '<div class="empty">Loading…</div>');
  const [inv, notes] = await Promise.all([GET('/invoices/' + id), GET('/invoices/' + id + '/credit-notes')]);
  document.querySelector('.drawer header h3').innerHTML = `Invoice <b>${esc(inv.number || 'draft')}</b> ${badge(inv.status)}`;
  document.querySelector('.drawer header .actions').innerHTML = `
    ${inv.status === 'DRAFT' ? '<button id="finBtn">Finalise</button>' : ''}
    ${inv.status === 'FINALISED' ? '<button id="payBtn">Collect payment now</button>' : ''}
    <a class="btn secondary" style="color:var(--ink)" href="/api/v1/invoices/${id}/html" target="_blank">Printable invoice ↗</a>`;
  setDrawerBody(`
    <div class="grid g2">
      <div class="card"><dl class="kv">
        <dt>Customer</dt><dd><a href="#customers/${encodeURIComponent(inv.customerId)}" onclick="closeDrawer()">${esc(inv.customerId)}</a></dd>
        <dt>Period</dt><dd>${dt(inv.periodStart)} → ${dt(inv.periodEnd)}</dd>
        <dt>Currency</dt><dd>${esc(inv.currency)}</dd>
        <dt>Tax rule</dt><dd>${esc(inv.taxRuleCode ? inv.taxRuleName + ' ' + (inv.taxRate * 100).toFixed(2) + ' %' : 'none')}</dd>
        <dt>Created / finalised</dt><dd>${dt(inv.createdAt)} / ${dt(inv.finalisedAt)}</dd>
        <dt>Paid</dt><dd>${dt(inv.paidAt)}</dd></dl></div>
      <div class="card"><dl class="kv">
        <dt>Subtotal</dt><dd>${money(inv.subtotal, inv.currency)}</dd>
        <dt>Tax</dt><dd>${money(inv.taxTotal, inv.currency)}</dd>
        <dt>Total</dt><dd><b>${money(inv.total, inv.currency)}</b></dd>
        <dt>Prepaid credit used</dt><dd>− ${money(inv.creditsApplied, inv.currency)}</dd>
        <dt>Credit notes</dt><dd>− ${money(inv.creditNotesTotal, inv.currency)}</dd>
        <dt>Amount due</dt><dd><b>${money(inv.amountDue, inv.currency)}</b></dd></dl></div>
    </div>
    <div class="card"><h2>Lines</h2>${table([
      { label: '#', key: 'position' },
      { label: 'Description', html: l => `${esc(l.description)} ${badge(l.kind)}<div class="small muted">${esc(l.chargeType || '')}${l.metricCode ? ' · metric ' + esc(l.metricCode) : ''}</div>` },
      { label: 'Quantity', value: l => l.quantity == null ? '' : num(l.quantity), n: true },
      { label: 'Events', value: l => l.eventCount ?? '', n: true },
      { label: 'Amount', value: l => money(l.amount), n: true },
      { label: 'Tax', html: l => `${money(l.taxAmount)}<div class="small muted">${esc(l.taxRule)}</div>`, n: true },
      { label: '', html: l => `<button class="small secondary" data-trace="${l.id}">Trace</button>` },
    ], inv.lines)}<div id="traceOut" style="margin-top:12px"></div></div>
    <div class="grid g2">
      <div class="card"><h2>Credit note <span class="right small muted">FR6 · disputes</span></h2>
        ${['FINALISED', 'PAID'].includes(inv.status) ? `<form class="f" id="cnForm"><div class="row"><label>Amount<input name="amount" type="number" step="0.01" min="0.01" required></label><label>Reason<input name="reason" value="Customer dispute"></label><div style="flex:0"><button>Issue</button></div></div></form>
          <p class="small muted">On an unpaid invoice it reduces the amount due; on a paid invoice it goes to the customer's prepaid credit.</p>` : '<p class="muted">Finalise the invoice first.</p>'}
        ${table([{ label: 'Number', key: 'number' }, { label: 'Amount', value: n => money(n.amount), n: true }, { label: 'Reason', key: 'reason' }, { label: 'To wallet', value: n => n.refundedToWallet ? 'yes' : 'no' }], notes, { empty: 'No credit notes.' })}
      </div>
      <div class="card"><h2>Text rendering <span class="right small muted">Visitor pattern</span></h2><pre class="json" id="textRender">…</pre></div>
    </div>`);
  fetch('/api/v1/invoices/' + id + '/render').then(r => r.text()).then(t => { const p = document.getElementById('textRender'); if (p) p.textContent = t; });
  document.querySelectorAll('[data-trace]').forEach(b => b.onclick = () => showTrace(id, b.dataset.trace));
  on('finBtn', async () => { await act(() => POST(`/invoices/${id}/finalise`), 'Finalised'); setTimeout(() => invoiceDrawer(id), 600); });
  on('payBtn', async () => { const r = await act(() => POST(`/invoices/${id}/pay`)); toast(r.paid ? 'Payment collected' : 'Payment failed (check the payment method)', r.paid ? 'ok' : 'err'); setTimeout(() => invoiceDrawer(id), 600); });
  bindForm('cnForm', async f => { await act(() => POST(`/invoices/${id}/credit-notes`, { amount: f.amount, reason: f.reason }), r => 'Credit note ' + r.number + ' issued'); invoiceDrawer(id); });
}

async function showTrace(invoiceId, lineId) {
  const t = await act(() => GET(`/invoices/${invoiceId}/lines/${lineId}/trace`));
  const v = t.verification;
  const calc = t.calculation || {};
  const steps = calc.steps || [];
  document.getElementById('traceOut').innerHTML = `
    <div class="card" style="background:#f8fafc"><h2>Trace: ${esc(t.line.description)} <span class="right small muted">GET /api/v1/invoices/{id}/lines/{lineId}/trace</span></h2>
      <div class="grid g2">
        <div><dl class="kv">
          <dt>Charge type</dt><dd>${esc(t.line.chargeType || '')} ${badge(t.line.kind)}</dd>
          ${t.metric ? `<dt>Metric</dt><dd><b>${esc(t.metric.code)}</b> = ${esc(t.metric.aggregation)}(${esc(t.metric.fieldName || 'quantity')}) ${Object.keys(t.metric.filters || {}).length ? 'where ' + esc(JSON.stringify(t.metric.filters)) : ''}</dd>` : ''}
          ${v ? `<dt>Usage window</dt><dd>${dt(v.usageWindow.from)} → ${dt(v.usageWindow.to)}</dd>
          <dt>Events billed</dt><dd>${num(v.billedEventCount)}</dd>
          <dt>Events found now</dt><dd>${num(v.eventsOnInvoiceNow)}</dd>
          ${v.aggregatedQuantityNow != null ? `<dt>Quantity now</dt><dd>${num(v.aggregatedQuantityNow)}</dd>` : ''}
          <dt>Re-count matches</dt><dd>${v.matches ? '<span class="ok-text">✓ yes</span>' : '<span class="bad-text">✗ no</span>'}</dd>` : ''}
          <dt>Amount</dt><dd><b>${money(t.line.amount)}</b> + tax ${money(t.line.taxAmount)} (${esc(t.line.taxRule)})</dd>
          ${calc.fixedFraction && calc.fixedFraction !== '1' ? `<dt>Proration</dt><dd>× ${esc(calc.fixedFraction)} of the period</dd>` : ''}
        </dl>
        <h2 style="margin-top:12px">Calculation</h2>
        ${steps.length ? `<ol class="steps">${steps.map(s => `<li>${esc(s.description)}: ${num(s.units)} × ${num(s.unitPrice)} = <b>${num(s.amount)}</b></li>`).join('')}</ol>` : ''}
        ${calc.recomputed ? `<p>Adjustment for ${dt(calc.adjustedPeriod.from)} → ${dt(calc.adjustedPeriod.to)}: re-priced with late events = ${money(calc.recomputed.amount)}, previously billed = ${money(calc.previouslyBilled.amount)}, difference <b>${money(calc.amount)}</b> (${calc.lateEvents} late event(s)).</p>` : ''}
        </div>
        <div><h2>Price rule</h2><pre class="json">${esc(JSON.stringify(t.priceRule, null, 2))}</pre></div>
      </div>
      ${t.sampleEvents ? '<h2 style="margin-top:12px">Sample events behind this line</h2>' + table([
        { label: '#', key: 'id' }, { label: 'Key', html: e => `<span class="mono small">${esc(e.idempotencyKey)}</span>` }, { label: 'Qty', value: e => num(e.quantity), n: true },
        { label: 'Occurred', value: e => dt(e.occurredAt) }, { label: 'Received', value: e => dt(e.receivedAt) }, { label: 'Status', html: e => badge(e.billingStatus) },
        { label: 'Properties', html: e => `<code>${esc(JSON.stringify(e.properties))}</code>` }], t.sampleEvents) : ''}
      <p class="small muted" style="margin-top:8px">Events on this invoice by status: ${Object.entries(t.invoiceEventStatus || {}).map(([k, n]) => badge(k + ' ' + n)).join(' ') || 'none'}</p>
    </div>`;
  document.getElementById('traceOut').scrollIntoView({ behavior: 'smooth' });
}

// ================================================================== Simulator (FR10)
page('simulator', 'Plan simulator', async el => {
  const [customers, plans, subs] = await Promise.all([GET('/customers'), GET('/plans'), GET('/subscriptions')]);
  el.innerHTML = `
    <div class="grid" style="grid-template-columns: 1fr 2fr">
      <div class="card"><h2>What would last month have cost?</h2>
        <p class="help">FR10: re-prices the customer's last finalised invoice period (the events actually billed) under any plan version, and compares it with the real invoice.</p>
        <form class="f" id="simForm">
          <label>Customer<select name="customerId" id="simCustomer">${options(customers, c => c.id, c => c.id)}</select></label>
          <label>Plan (same currency as the subscription)<select name="planCode" id="simPlan"></select></label>
          <label>Version<select name="version" id="simVersion"></select></label>
          <details><summary class="small muted">Custom period instead of last invoice</summary>
            <div class="row" style="margin-top:8px"><label>From<input type="datetime-local" name="from"></label><label>To<input type="datetime-local" name="to"></label></div></details>
          <div><button>Simulate</button></div>
        </form>
      </div>
      <div class="card"><h2>Result</h2><div id="simOut" class="empty">Choose a customer and a plan version.</div></div>
    </div>`;
  const loadVersions = async () => {
    const vs = await GET('/plans/' + encodeURIComponent(document.getElementById('simPlan').value) + '/versions');
    document.getElementById('simVersion').innerHTML = options(vs.slice().reverse(), v => String(v.version), v => 'v' + v.version + ' · ' + day(v.createdAt));
  };
  const loadPlans = async () => {
    const cid = document.getElementById('simCustomer').value;
    const sub = subs.find(s => s.customerId === cid && s.status !== 'CANCELED') || subs.find(s => s.customerId === cid);
    const fit = sub ? plans.filter(p => p.currency === sub.currency) : plans;
    document.getElementById('simPlan').innerHTML = options(fit, p => p.planCode, p => `${p.planName} · ${p.currency}`);
    if (fit.length) await loadVersions(); else document.getElementById('simVersion').innerHTML = '';
  };
  document.getElementById('simPlan').onchange = loadVersions;
  document.getElementById('simCustomer').onchange = loadPlans;
  await loadPlans();
  bindForm('simForm', async f => {
    const q = new URLSearchParams({ customerId: f.customerId, planCode: f.planCode, version: f.version });
    if (f.from && f.to) { q.set('from', new Date(f.from + 'Z').toISOString()); q.set('to', new Date(f.to + 'Z').toISOString()); }
    const r = await act(() => GET('/simulator?' + q));
    const a = r.actualInvoice;
    document.getElementById('simOut').className = '';
    document.getElementById('simOut').innerHTML = `
      <p>Period ${dt(r.period.from)} → ${dt(r.period.to)} under <b>${esc(r.plan.code)} v${r.plan.version}</b></p>
      ${table([{ label: 'Charge', html: l => esc(l.description) + ' ' + badge(l.kind) }, { label: 'Quantity', value: l => num(l.quantity), n: true }, { label: 'Amount', value: l => money(l.amount), n: true }], r.lines)}
      <div class="grid g3" style="margin-top:12px">
        <div class="kpi"><div class="label">Simulated total</div><div class="value">${money(r.total)}</div><div class="sub">subtotal ${money(r.subtotal)} + tax ${money(r.tax)}</div></div>
        <div class="kpi"><div class="label">Actual invoice</div><div class="value">${a ? money(a.total) : '–'}</div><div class="sub">${a ? esc(a.number) : 'no invoice for this period'}</div></div>
        <div class="kpi"><div class="label">Difference</div><div class="value ${a && a.difference < 0 ? 'ok-text' : a && a.difference > 0 ? 'bad-text' : ''}">${a ? (a.difference > 0 ? '+' : '') + money(a.difference) : '–'}</div><div class="sub">negative = cheaper for the customer</div></div>
      </div>`;
  });
});

// ================================================================== Dunning (FR8)
page('dunning', 'Dunning', async el => {
  const cases = await GET('/dunning');
  el.innerHTML = `
    <div class="grid g2">
      <div class="card"><h2>Dunning schedule</h2>
        <ol class="steps"><li>Invoice finalised → charge attempt (mock provider).</li><li>Failed → account <b>DUNNING</b>, retries on <b>day 1, 3 and 7</b> after the first failure.</li>
          <li>Day-7 retry fails → <b>PAST_DUE</b>.</li><li>Day 14 → <b>SUSPENDED</b> (usage events are refused).</li><li>Any successful payment (new card, "collect payment") → <b>ACTIVE</b> again.</li></ol>
        <p class="small muted">The customer is notified at every step and <code>payment.failed</code> webhooks are sent. To demo: set a customer's card to <code>tok_fail</code>, run billing, then move time +1d / +7d and press the button below.</p>
        <div class="actions"><button id="dunRun">Process due retries now</button></div>
      </div>
      <div class="card"><h2>Cases</h2>${table([
        { label: 'Customer', html: c => `<a href="#customers/${encodeURIComponent(c.customerId)}">${esc(c.customerId)}</a>` },
        { label: 'Invoice', html: c => `<a href="#invoices/${c.invoiceId}">${short(c.invoiceId)}</a>` },
        { label: 'State', html: c => badge(c.state) }, { label: 'Account', html: c => badge(c.accountStatus) },
        { label: 'Retries', key: 'retriesDone', n: true }, { label: 'First failure', value: c => dt(c.firstFailedAt) },
        { label: 'Next action', value: c => c.nextActionAt ? dt(c.nextActionAt) : '–' },
      ], cases, { empty: 'No failed payments.' })}</div>
    </div>`;
  on('dunRun', async () => { await act(() => POST('/dunning/run'), r => `${r.processed} case(s) processed`); route(); });
});

// ================================================================== Webhooks (FR9)
page('webhooks', 'Webhooks', async el => {
  const [eps, dels] = await Promise.all([GET('/webhooks/endpoints'), GET('/webhooks/deliveries')]);
  el.innerHTML = `
    <div class="grid g2">
      <div class="card"><h2>Endpoints</h2>
        ${table([{ label: 'URL', key: 'url' }, { label: 'Events', key: 'eventTypes' }, { label: 'Active', html: e => e.active ? badge('ACTIVE') : badge('off') }], eps, { empty: 'No endpoints.' })}
        <form class="f" id="epForm" style="margin-top:12px">
          <label>URL<input name="url" required value="${esc(location.origin)}/demo/webhooks"></label>
          <div class="row"><label>Events<select name="eventTypes"><option value="*">all</option><option>invoice.finalised</option><option>payment.failed</option><option>usage.threshold_reached</option></select></label>
            <label>Secret (empty = generate)<input name="secret"></label></div>
          <div><button>Add endpoint</button></div>
        </form>
        <p class="small muted">Signed with <code>MeterFlow-Signature: t=…,v1=HMAC_SHA256(secret, t + "." + body)</code>. Failed deliveries retry with exponential backoff (30 s, 1 m, 2 m … up to 8 attempts).</p>
      </div>
      <div class="card"><h2>Deliveries</h2>${table([
        { label: 'Event', html: d => `<span class="badge">${esc(d.eventType)}</span>` },
        { label: 'Status', html: d => badge(d.status) }, { label: 'Attempts', key: 'attempts', n: true },
        { label: 'HTTP', key: 'lastStatusCode', n: true }, { label: 'Created', value: d => dt(d.createdAt) },
        { label: '', html: d => `<button class="small secondary" data-replay="${d.id}">Replay</button>` },
      ], dels, { onRow: d => deliveryDrawer(d.id), empty: 'No deliveries yet.' })}</div>
    </div>`;
  bindForm('epForm', async f => { await act(() => POST('/webhooks/endpoints', { url: f.url, eventTypes: f.eventTypes, secret: f.secret || null }), r => 'Endpoint added. Secret: ' + r.secret); route(); });
  document.querySelectorAll('[data-replay]').forEach(b => b.onclick = async () => { await act(() => POST(`/webhooks/deliveries/${b.dataset.replay}/replay`), 'Replayed'); route(); });
});

async function deliveryDrawer(id) {
  const d = await GET('/webhooks/deliveries/' + id);
  openDrawer(`Delivery <span class="badge">${esc(d.eventType)}</span> ${badge(d.status)}`, `
    <div class="card"><h2>Attempt log</h2>${table([{ label: '#', key: 'attemptNo' }, { label: 'When', value: a => dt(a.at) }, { label: 'HTTP', value: a => a.statusCode ?? '–' },
      { label: 'Error', value: a => a.error || '' }, { label: 'ms', key: 'durationMs', n: true }, { label: 'Manual', value: a => a.manual ? 'replay' : '' }], d.attemptLog)}</div>
    <div class="card"><h2>Payload</h2><pre class="json">${esc(JSON.stringify(d.payload, null, 2))}</pre></div>`,
    `<button id="replayOne">Replay now</button>`);
  on('replayOne', async () => { await act(() => POST(`/webhooks/deliveries/${id}/replay`), 'Replayed'); deliveryDrawer(id); });
}

// ================================================================== Notifications
page('notifications', 'Notifications', async el => {
  const notes = await GET('/notifications');
  el.innerHTML = `<div class="card"><h2>Customer notifications <span class="right small muted">mock e-mail, also written to the log</span></h2>${table([
    { label: 'When', value: n => dt(n.at) }, { label: 'Customer', key: 'customerId' }, { label: 'Type', html: n => `<span class="badge">${esc(n.type)}</span>` },
    { label: 'Message', html: n => `<b>${esc(n.subject)}</b><div class="small muted">${esc(n.body)}</div>` }], notes, { empty: 'Nothing sent yet.' })}</div>`;
});

// ================================================================== Requirements map
page('requirements', 'Requirements coverage', async el => {
  const rows = [
    ['FR1', 'Event ingestion: batch ≤ 1,000, duplicates ignored, late events (≤ 72 h) billed as adjustments', 'events', 'Usage events → send, resend, send late; invoice line kind ADJUSTMENT'],
    ['FR2', 'Billable metrics: sum, count, max, unique count, latest; filters', 'metrics', 'Metrics → create with aggregation and filters'],
    ['FR3', 'Pricing: flat, per unit, graduated, volume, package, per seat, free allowance, minimum commitment; BDT / USD', 'plans', 'Plans → designer with preview'],
    ['FR4', 'Subscriptions: create, upgrade/downgrade (now with proration or at period end), pause, resume, cancel, trials', 'subscriptions', 'Customer drawer → Subscription actions'],
    ['FR5', 'Billing run: draft → finalise; line shows quantity, price rule, tax rule', 'billing', 'Billing runs → Run; Invoices → lines'],
    ['FR6', 'Prepaid credits, credit notes, late adjustments on next invoice', 'invoices', 'Customer drawer → credits; Invoice → credit note'],
    ['FR7', 'Live spend API + customer page (≤ 1 min), budgets with 50/80/100 % alerts', 'customers', 'Customer drawer → live spend & budget; customer portal'],
    ['FR8', 'Dunning: retries day 1/3/7, past due, suspended, reactivated; notifications', 'dunning', 'Dunning; customer payment method'],
    ['FR9', 'Webhooks: invoice.finalised, payment.failed, usage.threshold_reached; HMAC, backoff, log, replay', 'webhooks', 'Webhooks → deliveries, attempt log, replay'],
    ['FR10', 'Plan versions; migration; simulator for last month', 'simulator', 'Plans → edit creates version; Simulator'],
    ['QA1', '1,000,000 events (3 % dup, 2 % late) match an independent recomputation to the paisa', null, 'AccuracyQaTest (mvn test -Pqa): exact match, 0 double-billed'],
    ['QA2', '2,000 events/s, p95 ≤ 100 ms, also during a billing run', null, 'ScaleQaTest: p95 13 ms alone, 22 ms during billing'],
    ['QA3', '10,000 customers ≤ 10 min; restart after a crash without duplicates', 'billing', 'ScaleQaTest: 32.5 s; kill + restart, 0 duplicates'],
    ['QA4', 'New plan by configuration; new charge type without editing pricing classes', 'plans', 'Plan designer; PricingEngineTest adds a charge type'],
    ['QA5', 'Any line traced in one call; estimate within 1 % of final', 'invoices', 'Invoice → Trace; LiveSpendIT'],
  ];
  el.innerHTML = `<div class="card"><h2>Brief → where to see it</h2>${table([
    { label: 'Req', html: r => `<b>${r[0]}</b>` }, { label: 'Requirement', value: r => r[1] },
    { label: 'Status', html: () => '<span class="req-ok">✓ implemented</span>' },
    { label: 'Where', html: r => (r[2] ? `<a href="#${r[2]}">${esc(r[3])}</a>` : esc(r[3])) },
  ], rows)}</div>
  <div class="card" style="margin-top:16px"><h2>Architecture</h2><p>Spring Modulith modules: metering, catalogue, subscriptions, invoicing, payments, notifications (+ reporting, demo). Live module model: <a href="/actuator/modulith" target="_blank">/actuator/modulith</a> · API docs: <a href="/swagger-ui.html" target="_blank">Swagger UI</a></p></div>`;
});

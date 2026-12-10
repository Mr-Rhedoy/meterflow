/* Dashboard, metrics, plans (FR2, FR3, FR10). */
'use strict';

// ================================================================== Dashboard
page('dashboard', 'Dashboard', async el => {
  const [d, runs, notes] = await Promise.all([GET('/dashboard'), GET('/billing-runs'), GET('/notifications')]);
  const subs = d.subscriptionsByStatus || {};
  const live = (subs.ACTIVE || 0) + (subs.TRIALING || 0) + (subs.PAUSED || 0);
  const rev = d.revenueByCurrency || [];
  const revTxt = rev.length ? rev.map(r => money(r.invoiced, r.currency)).join('<br>') : '–';
  const outTxt = rev.length ? rev.map(r => money(r.outstanding, r.currency)).join('<br>') : '–';
  const dunningOpen = Object.entries(d.dunningByState || {}).filter(([k]) => k !== 'RESOLVED').reduce((a, [, v]) => a + v, 0);
  const whFailed = (d.webhooksByStatus || {}).FAILED || 0;
  el.innerHTML = `
    <div class="grid g4">
      <div class="card kpi"><div class="label">Customers</div><div class="value">${num(d.customers)}</div><div class="sub">${live} live subscriptions</div></div>
      <div class="card kpi"><div class="label">Usage events</div><div class="value">${num(d.eventsTotal)}</div><div class="sub">${num(d.eventsLast24h)} in the last 24 h · queue ${num(d.queueDepth)}</div></div>
      <div class="card kpi"><div class="label">Invoiced</div><div class="value" style="font-size:20px">${revTxt}</div><div class="sub">finalised + paid</div></div>
      <div class="card kpi"><div class="label">Outstanding</div><div class="value" style="font-size:20px">${outTxt}</div><div class="sub">${dunningOpen} open dunning case(s) · ${whFailed} failed webhook(s)</div></div>
    </div>
    <div class="grid g2" style="margin-top:16px">
      <div class="card"><h2>Usage events per day <span class="right small muted">last 30 days</span></h2>${barChart((d.eventsByDay || []).map(x => ({ label: x.day.slice(5), value: x.events })))}</div>
      <div class="card"><h2>Invoiced per month</h2>${barChart((d.revenueByMonth || []).map(x => ({ label: x.month + ' ' + x.currency, value: x.total })), { color: '#3b82f6' })}</div>
    </div>
    <div class="grid g3" style="margin-top:16px">
      <div class="card"><h2>Subscriptions</h2><div class="pill-list">${Object.entries(subs).map(([k, v]) => badge(k + ' ' + v, undefined)).join('') || '<span class="muted">none</span>'}</div>
        <h2 style="margin-top:16px">Invoices</h2><div class="pill-list">${Object.entries(d.invoicesByStatus || {}).map(([k, v]) => badge(k + ' ' + v)).join('') || '<span class="muted">none</span>'}</div>
        <h2 style="margin-top:16px">Events by billing status</h2><div class="pill-list">${Object.entries(d.eventsByBillingStatus || {}).map(([k, v]) => badge(k + ' ' + v)).join('') || '<span class="muted">none</span>'}</div>
        <h2 style="margin-top:16px">Accounts</h2><div class="pill-list">${Object.entries(d.accountsByStatus || {}).map(([k, v]) => badge(k + ' ' + v)).join('') || '<span class="muted">all active</span>'}</div>
      </div>
      <div class="card"><h2>Recent billing runs <a class="right small" href="#billing">open</a></h2>${table([
        { label: 'Run', html: r => '#' + r.jobExecutionId },
        { label: 'For', value: r => dt(r.runAt) },
        { label: 'Status', html: r => badge(r.status) },
        { label: 'Billed', key: 'subscriptionsBilled', n: true },
      ], runs.slice(0, 6), { empty: 'No billing run yet.' })}</div>
      <div class="card"><h2>Latest notifications <a class="right small" href="#notifications">open</a></h2>${table([
        { label: 'Customer', key: 'customerId' },
        { label: 'Type', html: n => `<span class="badge">${esc(n.type)}</span>` },
        { label: 'Subject', key: 'subject' },
      ], notes.slice(0, 6), { empty: 'No notifications yet.' })}</div>
    </div>
    <div class="card" style="margin-top:16px">
      <h2>Guided demo: see every requirement in five minutes</h2>
      <ol class="steps">
        <li><a href="#customers">Customers</a>: open <b>acme</b> to see its subscription, live spend, budget, credits and payment method.</li>
        <li><a href="#events">Usage events</a>: send a batch, resend it (duplicates are ignored), send a late event.</li>
        <li>Move <b>business time</b> forward with <b>+30d</b> at the top, then <a href="#billing">Billing runs</a> → <b>Run billing now</b>.</li>
        <li><a href="#invoices">Invoices</a>: open the invoice, click <b>Trace</b> on any line, issue a credit note.</li>
        <li>Set acme's card to <code>tok_fail</code> before billing, then use +1d/+7d and <a href="#dunning">Dunning</a> to watch retries, past due and suspension.</li>
        <li><a href="#webhooks">Webhooks</a> shows signed deliveries; <a href="#simulator">Simulator</a> re-prices last month under plan v2; <a href="#requirements">Requirements</a> maps every FR to a screen.</li>
      </ol>
    </div>`;
});

// ================================================================== Metrics (FR2)
page('metrics', 'Billable metrics', async el => {
  const metrics = await GET('/metrics');
  el.innerHTML = `
    <div class="grid g2">
      <div class="card"><h2>Metrics</h2><p class="help">FR2: how raw events become a billable quantity. Filters restrict which events count.</p>
        ${table([
          { label: 'Code', html: m => `<b>${esc(m.code)}</b><div class="small muted">${esc(m.name)}</div>` },
          { label: 'Aggregation', html: m => badge(m.aggregation, 'brand') },
          { label: 'Field', value: m => m.fieldName || 'quantity' },
          { label: 'Filters', html: m => Object.keys(m.filters || {}).length ? `<code>${esc(JSON.stringify(m.filters))}</code>` : '<span class="muted">none</span>' },
        ], metrics, { empty: 'No metrics yet.' })}
      </div>
      <div class="card"><h2>New metric</h2>
        <form class="f" id="metricForm">
          <div class="row"><label>Code<input name="code" required placeholder="api_calls"></label><label>Name<input name="name" placeholder="API calls"></label></div>
          <div class="row"><label>Aggregation<select name="aggregation">
              <option value="SUM">SUM – total of quantity (or a numeric property)</option>
              <option value="COUNT">COUNT – number of events</option>
              <option value="MAX">MAX – highest value (e.g. peak storage)</option>
              <option value="UNIQUE_COUNT">UNIQUE_COUNT – distinct values of a property</option>
              <option value="LATEST">LATEST – last value (e.g. seats)</option></select></label>
            <label>Field (property, optional; required for UNIQUE_COUNT)<input name="fieldName" placeholder="user_id"></label></div>
          <label>Filters (JSON: property → value or list)<textarea name="filters" style="min-height:70px">{}</textarea></label>
          <div class="small muted">Example: <code>{"region":"ap-south","endpoint":["/v1/chat","/v1/chat/stream"]}</code></div>
          <div><button>Create metric</button></div>
        </form>
      </div>
    </div>`;
  bindForm('metricForm', async f => {
    await act(() => POST('/metrics', { code: f.code, name: f.name || f.code, aggregation: f.aggregation,
      fieldName: f.fieldName || null, filters: JSON.parse(f.filters || '{}') }), 'Metric created');
    route();
  });
});

// ================================================================== Plans (FR3, FR10, QA4)
const CHARGE_TEMPLATES = {
  flat_fee: { type: 'flat_fee', name: 'Platform fee', amount: '1500' },
  per_unit: { type: 'per_unit', name: 'Storage', metric: 'storage_gb', unitPrice: '12' },
  graduated: { type: 'graduated', name: 'API calls', metric: 'api_calls', freeUnits: 10000, tiers: [{ upTo: 100000, unitPrice: '0.05' }, { upTo: null, unitPrice: '0.03' }] },
  volume: { type: 'volume', name: 'AI tokens', metric: 'ai_tokens', tiers: [{ upTo: 1000000, unitPrice: '0.00002' }, { upTo: null, unitPrice: '0.00001' }] },
  package: { type: 'package', name: 'SMS (per 1,000)', metric: 'sms_sent', packageSize: 1000, packagePrice: '300' },
  per_seat: { type: 'per_seat', name: 'Seats', metric: 'active_seats', unitPrice: '500' },
};

function planDesigner(prefill) {
  const def = prefill?.definition || { charges: [CHARGE_TEMPLATES.flat_fee, CHARGE_TEMPLATES.graduated] };
  return `
    <form class="f" id="planForm">
      <div class="row">
        <label>Plan code<input name="code" required value="${esc(prefill?.planCode || '')}" ${prefill ? 'readonly' : ''} placeholder="pro-bdt"></label>
        <label>Name<input name="name" value="${esc(prefill?.planName || '')}" ${prefill ? 'readonly' : ''} placeholder="Pro (BDT)"></label>
        <label>Currency<select name="currency">${options(['BDT', 'USD'], x => x, x => x, prefill?.currency || 'BDT')}</select></label>
        <label>Trial days<input name="trialDays" type="number" min="0" value="${esc(prefill?.trialDays ?? 0)}"></label>
      </div>
      <div class="actions">${Object.keys(CHARGE_TEMPLATES).map(t => `<button type="button" class="small secondary" data-add="${t}">+ ${t}</button>`).join('')}
        <button type="button" class="small secondary" id="addMin">+ minimum commitment</button></div>
      <label>Plan definition (JSON: charges + optional minimumCommitment; any usage charge may have freeUnits)
        <textarea name="definition" id="planJson" style="min-height:260px">${esc(JSON.stringify(def, null, 2))}</textarea></label>
      <div class="card" style="background:#f8fafc">
        <h2>Price preview <span class="right small muted">try the plan on sample usage before saving</span></h2>
        <div class="row"><label>Sample usage (JSON metric → quantity)<input id="previewUsage" value='{"api_calls":150000,"sms_sent":2500,"storage_gb":40,"active_seats":12,"ai_tokens":3000000}'></label>
          <label style="max-width:160px">Share of period<input id="previewFraction" value="1"></label>
          <div style="flex:0"><button type="button" class="secondary" id="previewBtn">Preview</button></div></div>
        <div id="previewOut"></div>
      </div>
      <div><button>${prefill ? 'Save as new version' : 'Create plan'}</button></div>
    </form>`;
}

function bindPlanDesigner(prefill) {
  const ta = document.getElementById('planJson');
  document.querySelectorAll('[data-add]').forEach(b => b.onclick = () => {
    try {
      const d = JSON.parse(ta.value);
      d.charges = d.charges || [];
      d.charges.push(CHARGE_TEMPLATES[b.dataset.add]);
      ta.value = JSON.stringify(d, null, 2);
    } catch (e) { toast('Fix the JSON first: ' + e.message, 'err'); }
  });
  document.getElementById('addMin').onclick = () => {
    const d = JSON.parse(ta.value); d.minimumCommitment = '5000'; ta.value = JSON.stringify(d, null, 2);
  };
  on('previewBtn', async () => {
    const f = formData(document.getElementById('planForm'));
    const r = await act(() => POST('/plans/preview', { currency: f.currency, definition: JSON.parse(ta.value),
      usage: JSON.parse(document.getElementById('previewUsage').value || '{}'),
      fixedFraction: document.getElementById('previewFraction').value || '1' }));
    const leaves = [];
    const walk = n => (n.children && n.children.length) ? n.children.forEach(walk) : leaves.push(n);
    walk(r);
    document.getElementById('previewOut').innerHTML = table([
      { label: 'Charge', html: l => `<b>${esc(l.name)}</b> ${badge(l.kind)} <span class="small muted">${esc(l.type)}</span>` },
      { label: 'Quantity', value: l => l.metric ? num(l.quantity) + ' ' + l.metric : '', n: true },
      { label: 'How', html: l => `<ul class="steps small">${(l.steps || []).map(s => `<li>${esc(s.description)}: ${num(s.units)} × ${num(s.unitPrice)} = ${num(s.amount)}</li>`).join('')}</ul>` },
      { label: 'Amount', value: l => money(l.amount.amount, l.amount.currency), n: true },
    ], leaves) + `<div style="text-align:right;margin-top:8px"><b>Total ${money(r.amount.amount, r.amount.currency)}</b> (before tax)</div>`;
  });
  bindForm('planForm', async f => {
    const body = { currency: f.currency, trialDays: Number(f.trialDays || 0), definition: JSON.parse(f.definition) };
    if (prefill) {
      const v = await act(() => PUT('/plans/' + encodeURIComponent(prefill.planCode), body), r => `Saved ${r.planCode} v${r.version}. Existing subscriptions stay on their version until migrated.`);
      location.hash = '#plans/' + v.planCode;
    } else {
      const v = await act(() => POST('/plans', { ...body, code: f.code, name: f.name || f.code }), 'Plan created');
      location.hash = '#plans/' + v.planCode;
    }
    closeDrawer();
  });
}

function chargeSummary(c) {
  const parts = [`<b>${esc(c.name || c.type)}</b> <span class="badge brand">${esc(c.type)}</span>`];
  if (c.metric) parts.push(`on <code>${esc(c.metric)}</code>`);
  if (c.amount) parts.push(`${esc(c.amount)} per period`);
  if (c.unitPrice) parts.push(`${esc(c.unitPrice)} per unit`);
  if (c.packageSize) parts.push(`${esc(c.packagePrice)} per ${esc(c.packageSize)}`);
  if (c.freeUnits) parts.push(`<span class="badge ok">${esc(c.freeUnits)} free</span>`);
  if (c.tiers) parts.push('tiers: ' + c.tiers.map(t => `${t.upTo == null ? '∞' : '≤' + t.upTo} @ ${t.unitPrice}`).join(', '));
  return parts.join(' ');
}

page('plans', 'Plans & versions', async (el, [code]) => {
  const [plans, types] = await Promise.all([GET('/plans'), GET('/charge-types')]);
  el.innerHTML = `
    <div class="card"><h2>Plans <span class="right"><button id="newPlan">New plan</button></span></h2>
      <p class="help">FR3 / FR10 / QA4: a plan is configuration (JSON), never code. Editing creates a new immutable version. Available charge types: ${types.map(t => `<code>${esc(t)}</code>`).join(' ')}</p>
      ${table([
        { label: 'Plan', html: p => `<b>${esc(p.planName)}</b><div class="small muted">${esc(p.planCode)}</div>` },
        { label: 'Latest', html: p => `v${p.version}` },
        { label: 'Currency', key: 'currency' },
        { label: 'Trial', value: p => p.trialDays ? p.trialDays + ' days' : '–' },
        { label: 'Charges', html: p => (p.definition.charges || []).map(chargeSummary).join('<br>') + (p.definition.minimumCommitment ? `<br><span class="badge warn">minimum ${esc(p.definition.minimumCommitment)}</span>` : '') },
      ], plans, { onRow: p => location.hash = '#plans/' + p.planCode, empty: 'No plans yet.' })}
    </div>
    <div id="planDetail" style="margin-top:16px"></div>`;
  on('newPlan', () => { openDrawer('New plan', `<div class="card">${planDesigner(null)}</div>`); bindPlanDesigner(null); });
  if (code) {
    const versions = await GET('/plans/' + encodeURIComponent(code) + '/versions');
    const latest = versions[versions.length - 1];
    document.getElementById('planDetail').innerHTML = `
      <div class="card"><h2>${esc(latest.planName)} — versions <span class="right"><button id="editPlan">Edit (creates v${latest.version + 1})</button></span></h2>
        ${table([
          { label: 'Version', html: v => `<b>v${v.version}</b>` },
          { label: 'Created', value: v => dt(v.createdAt) },
          { label: 'Currency', key: 'currency' },
          { label: 'Definition', html: v => `<pre class="json">${esc(JSON.stringify(v.definition, null, 2))}</pre>` },
        ], versions.slice().reverse())}
      </div>`;
    on('editPlan', () => { openDrawer(`Edit ${esc(latest.planCode)} → new version`, `<div class="card">${planDesigner(latest)}</div>`); bindPlanDesigner(latest); });
  }
});

// ================================================================== Tax rules
page('taxes', 'Tax rules', async el => {
  const rules = await GET('/tax-rules');
  el.innerHTML = `<div class="grid g2">
    <div class="card"><h2>Tax rules</h2><p class="help">FR5: every invoice line shows the configured tax rule; tax is computed per line (Visitor pattern).</p>
      ${table([{ label: 'Code', key: 'code' }, { label: 'Name', key: 'name' }, { label: 'Rate', value: r => (Number(r.rate) * 100).toFixed(2) + ' %', n: true }], rules)}</div>
    <div class="card"><h2>Add or change a rule</h2><form class="f" id="taxForm">
      <div class="row"><label>Code<input name="code" required placeholder="VAT15"></label><label>Name<input name="name" required placeholder="VAT"></label>
      <label>Rate (0.15 = 15 %)<input name="rate" required placeholder="0.15"></label></div><div><button>Save</button></div></form></div></div>`;
  bindForm('taxForm', async f => { await act(() => POST('/tax-rules', f), 'Saved'); route(); });
});

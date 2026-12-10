/* Customers (with detail drawer), subscriptions (FR4), usage events (FR1). */
'use strict';

// ================================================================== Customers
page('customers', 'Customers', async (el, [openId]) => {
  const [customers, subs, rules, plans, allVersions] = await Promise.all([GET('/customers'), GET('/subscriptions'), GET('/tax-rules'), GET('/plans'), GET('/plan-versions')]);
  const subOf = id => subs.find(s => s.customerId === id && ['TRIALING', 'ACTIVE', 'PAUSED'].includes(s.status)) || subs.find(s => s.customerId === id);
  const planLabel = id => { const p = allVersions.find(x => x.id === id); return p ? `${p.planCode} v${p.version}` : short(id); };
  el.innerHTML = `
    <div class="grid" style="grid-template-columns: 2fr 1fr">
      <div class="card"><h2>Customers</h2><p class="help">Click a customer to manage its subscription, payment method, credits, budget and invoices.</p>
        ${table([
          { label: 'Customer', html: c => `<b>${esc(c.id)}</b><div class="small muted">${esc(c.name)}</div>` },
          { label: 'Subscription', html: c => { const s = subOf(c.id); return s ? badge(s.status) + ' <span class="small">' + esc(planLabel(s.planVersionId)) + '</span>' : '<span class="muted">none</span>'; } },
          { label: 'Currency', value: c => subOf(c.id)?.currency || '' },
          { label: 'Period ends', value: c => { const s = subOf(c.id); return s ? day(s.currentPeriodEnd) : ''; } },
          { label: 'Tax', value: c => c.taxRuleCode || '–' },
        ], customers, { onRow: c => customerDrawer(c.id), empty: 'No customers yet.' })}
      </div>
      <div class="card"><h2>New customer</h2>
        <form class="f" id="custForm">
          <label>Customer id<input name="id" required placeholder="acme"></label>
          <label>Name<input name="name" placeholder="Acme Ltd"></label>
          <label>E-mail<input name="email" type="email" placeholder="billing@acme.example"></label>
          <label>Tax rule<select name="taxRuleCode"><option value="">none</option>${options(rules, r => r.code, r => `${r.name} ${(r.rate * 100).toFixed(0)}% (${r.code})`)}</select></label>
          <hr class="sep">
          <label>Subscribe to plan (optional)<select name="plan"><option value="">later</option>${options(plans, p => p.planCode, p => `${p.planName} v${p.version} · ${p.currency}${p.trialDays ? ' · ' + p.trialDays + '-day trial' : ''}`)}</select></label>
          <div><button>Create</button></div>
        </form>
      </div>
    </div>`;
  bindForm('custForm', async f => {
    await act(() => POST('/customers', { id: f.id, name: f.name || f.id, email: f.email || null, taxRuleCode: f.taxRuleCode || null }));
    if (f.plan) await act(() => POST('/subscriptions', { customerId: f.id, planCode: f.plan, autoConvert: true }));
    toast('Customer created', 'ok');
    await route();
    customerDrawer(f.id);
  });
  if (openId) customerDrawer(openId);
});

async function customerDrawer(id) {
  openDrawer(`Customer <b>${esc(id)}</b>`, '<div class="empty">Loading…</div>',
    `<a class="btn secondary" style="color:var(--ink)" href="/portal.html?customer=${encodeURIComponent(id)}" target="_blank">Open customer portal ↗</a>`);
  const [c, subs, plans, pay, invs, notes] = await Promise.all([
    GET('/customers/' + encodeURIComponent(id)), GET('/customers/' + encodeURIComponent(id) + '/subscriptions'), GET('/plans'),
    GET('/customers/' + encodeURIComponent(id) + '/payments'), GET('/invoices?customerId=' + encodeURIComponent(id)),
    GET('/customers/' + encodeURIComponent(id) + '/notifications')]);
  const sub = subs.find(s => ['TRIALING', 'ACTIVE', 'PAUSED'].includes(s.status)) || subs[0];
  const cur = sub?.currency || 'BDT';
  const [credits, spend] = await Promise.all([
    GET(`/customers/${encodeURIComponent(id)}/credits?currency=${cur}`),
    sub ? GET('/customers/' + encodeURIComponent(id) + '/live-spend').catch(() => null) : null]);
  const known = {};
  plans.forEach(p => known[p.id] = p);
  const ids = sub ? [sub.planVersionId, sub.pendingPlanVersionId, ...sub.phases.map(p => p.planVersionId)].filter(x => x && !known[x]) : [];
  (await Promise.all([...new Set(ids)].map(x => GET('/plan-versions/' + x).catch(() => null)))).forEach(v => { if (v) known[v.id] = v; });
  const planById = pid => known[pid];
  const vLabel = pid => { const v = known[pid]; return v ? `${v.planName} v${v.version}` : short(pid); };
  const curPlan = sub ? planById(sub.planVersionId) : null;
  let versions = [];
  if (curPlan) versions = await GET('/plans/' + encodeURIComponent(curPlan.planCode) + '/versions');
  const curVersion = sub ? (versions.find(v => v.id === sub.planVersionId) || null) : null;

  const subHtml = sub ? `
    <dl class="kv">
      <dt>Status</dt><dd>${badge(sub.status)} ${sub.cancelAtPeriodEnd ? badge('cancels at period end', 'warn') : ''}</dd>
      <dt>Plan</dt><dd>${esc(vLabel(sub.planVersionId))} · ${esc(sub.currency)}</dd>
      ${sub.pendingPlanVersionId ? `<dt>Scheduled change</dt><dd>${badge('at period end', 'info')} → ${esc(vLabel(sub.pendingPlanVersionId))}</dd>` : ''}
      <dt>Current period</dt><dd>${dt(sub.currentPeriodStart)} → ${dt(sub.currentPeriodEnd)}</dd>
      ${sub.trialEnd ? `<dt>Trial ends</dt><dd>${dt(sub.trialEnd)} (${sub.autoConvert ? 'converts automatically' : 'expires'})</dd>` : ''}
      <dt>Plan history</dt><dd>${sub.phases.map(p => `${esc(vLabel(p.planVersionId))}: ${day(p.startsAt)} → ${p.endsAt ? day(p.endsAt) : 'now'}`).join('<br>')}</dd>
      ${sub.pauses.length ? `<dt>Pauses</dt><dd>${sub.pauses.map(p => `${dt(p.startsAt)} → ${p.endsAt ? dt(p.endsAt) : 'now'}`).join('<br>')}</dd>` : ''}
    </dl>
    <hr class="sep">
    <form class="f" id="changePlanForm">
      <div class="row">
        <label>Change plan (upgrade / downgrade)<select name="plan">${options(plans.filter(p => p.currency === sub.currency), p => p.planCode, p => `${p.planName} v${p.version}`)}</select></label>
        <label>When<select name="timing"><option value="IMMEDIATE">Immediately (prorated)</option><option value="PERIOD_END">At period end</option></select></label>
        <div style="flex:0"><button>Change plan</button></div>
      </div>
    </form>
    <form class="f" id="migrateForm" style="margin-top:8px">
      <div class="row">
        <label>Migrate to another version of ${esc(curPlan?.planCode || '')}<select name="version">${options(versions, v => String(v.version), v => 'v' + v.version + (v.id === sub.planVersionId ? ' (current)' : ''))}</select></label>
        <label>When<select name="timing"><option value="PERIOD_END">At period end</option><option value="IMMEDIATE">Immediately</option></select></label>
        <div style="flex:0"><button class="secondary">Migrate</button></div>
      </div>
    </form>
    <div class="actions" style="margin-top:10px">
      <button class="secondary" id="pauseBtn">Pause</button><button class="secondary" id="resumeBtn">Resume</button>
      <button class="warn" id="cancelEndBtn">Cancel at period end</button><button class="danger" id="cancelNowBtn">Cancel now</button>
    </div>` : `
    <p class="muted">No subscription.</p>
    <form class="f" id="subscribeForm"><div class="row"><label>Plan<select name="plan">${options(plans, p => p.planCode, p => `${p.planName} v${p.version} · ${p.currency}`)}</select></label>
    <div style="flex:0"><button>Subscribe</button></div></div></form>`;

  const spendHtml = spend ? `
    ${spend.note ? `<div class="callout">${esc(spend.note)}</div>` : ''}
    <div class="grid g3">
      <div class="kpi"><div class="label">Estimated total</div><div class="value">${money(spend.estimatedTotal, spend.currency)}</div><div class="sub">incl. tax ${money(spend.estimatedTax)}</div></div>
      <div class="kpi"><div class="label">Budget</div><div class="value">${spend.budget ? money(spend.budget, spend.currency) : '–'}</div><div class="sub">${spend.budgetUsedPercent != null ? spend.budgetUsedPercent + '% used' : 'not set'}</div></div>
      <div class="kpi"><div class="label">Alerts fired</div><div class="value">${spend.alertsFired.length ? spend.alertsFired.map(a => a + '%').join(' ') : '–'}</div><div class="sub">at 50 / 80 / 100 %</div></div>
    </div>
    ${table([{ label: 'Charge', html: l => esc(l.description) + ' ' + badge(l.kind) }, { label: 'Usage', value: l => l.quantity == null ? '' : num(l.quantity), n: true },
      { label: 'Events', value: l => l.eventCount ?? '', n: true }, { label: 'Amount', value: l => money(l.amount), n: true }], spend.lines, { empty: 'No charges yet.' })}
    <form class="f" id="budgetForm" style="margin-top:10px"><div class="row"><label>Monthly budget (${esc(spend.currency)})<input name="amount" type="number" step="0.01" min="1" placeholder="5000"></label><div style="flex:0"><button>Set budget</button></div></div></form>` :
    '<p class="muted">No live subscription.</p>';

  setDrawerBody(`
    <div class="grid g2">
      <div class="card"><h2>Profile</h2><dl class="kv"><dt>Name</dt><dd>${esc(c.name)}</dd><dt>E-mail</dt><dd>${esc(c.email || '–')}</dd><dt>Tax rule</dt><dd>${esc(c.taxRuleCode || 'none')}</dd><dt>Account</dt><dd>${badge(pay.status)}</dd></dl></div>
      <div class="card"><h2>Payment method <span class="right small muted">FR8 · mock provider</span></h2>
        <p class="help">Current: <code>${esc(pay.paymentMethod)}</code>. Setting a new card retries unpaid invoices straight away.</p>
        <div class="actions"><button class="secondary" data-tok="tok_ok">Card OK (tok_ok)</button><button class="secondary" data-tok="tok_fail">Declining card (tok_fail)</button><button class="secondary" data-tok="tok_insufficient">Insufficient funds</button></div>
      </div>
    </div>
    <div class="card"><h2>Subscription <span class="right small muted">FR4</span></h2>${subHtml}</div>
    <div class="card"><h2>Live spend this period <span class="right small muted">FR7</span></h2>${spendHtml}</div>
    <div class="grid g2">
      <div class="card"><h2>Prepaid credits <span class="right small muted">FR6</span></h2>
        <div class="kpi"><div class="label">Balance</div><div class="value">${money(credits.balance.balance, credits.balance.currency)}</div></div>
        <form class="f" id="topUpForm" style="margin-top:8px"><div class="row"><label>Add credit (${esc(cur)})<input name="amount" type="number" min="0.01" step="0.01" required></label><div style="flex:0"><button>Top up</button></div></div></form>
        ${table([{ label: 'When', value: e => dt(e.at) }, { label: 'Reason', key: 'reason' }, { label: 'Amount', value: e => money(e.amount), n: true }], credits.ledger.slice(0, 8), { empty: 'No credit movements.' })}
      </div>
      <div class="card"><h2>Payments & dunning</h2>
        ${table([{ label: 'When', value: a => dt(a.at) }, { label: 'Attempt', value: a => '#' + (a.attemptNo + 1) }, { label: 'Result', html: a => a.succeeded ? badge('PAID') : badge('FAILED') + ' <span class="small">' + esc(a.failureReason) + '</span>' }, { label: 'Amount', value: a => money(a.amount, a.currency), n: true }], pay.attempts.slice(0, 8), { empty: 'No payment attempts.' })}
        ${pay.dunningCases.length ? '<h2 style="margin-top:12px">Dunning cases</h2>' + table([{ label: 'Invoice', value: d => short(d.invoiceId) }, { label: 'State', html: d => badge(d.state) }, { label: 'Retries', key: 'retriesDone', n: true }, { label: 'Next action', value: d => d.nextActionAt ? dt(d.nextActionAt) : '–' }], pay.dunningCases) : ''}
      </div>
    </div>
    <div class="card"><h2>Invoices</h2>${table([
      { label: 'Number', html: i => `<b>${esc(i.number || 'draft')}</b>` }, { label: 'Period', value: i => day(i.periodStart) + ' → ' + day(i.periodEnd) },
      { label: 'Status', html: i => badge(i.status) }, { label: 'Total', value: i => money(i.total, i.currency), n: true }, { label: 'Due', value: i => money(i.amountDue), n: true }],
      invs, { onRow: i => invoiceDrawer(i.id), empty: 'No invoices yet. Move time past the period end and run billing.' })}</div>
    <div class="card"><h2>Notifications sent to this customer</h2>${table([{ label: 'When', value: n => dt(n.at) }, { label: 'Type', html: n => `<span class="badge">${esc(n.type)}</span>` }, { label: 'Message', html: n => `<b>${esc(n.subject)}</b><div class="small muted">${esc(n.body)}</div>` }], notes.slice().reverse(), { empty: 'None yet.' })}</div>
  `);

  const reload = () => customerDrawer(id);
  document.querySelectorAll('[data-tok]').forEach(b => b.onclick = async () => {
    await act(() => PUT(`/customers/${encodeURIComponent(id)}/payment-method`, { token: b.dataset.tok }), 'Payment method saved');
    setTimeout(reload, 600);
  });
  bindForm('changePlanForm', async f => { await act(() => POST(`/subscriptions/${sub.id}/change-plan`, { planCode: f.plan, timing: f.timing }), 'Plan changed'); reload(); });
  bindForm('migrateForm', async f => { await act(() => POST(`/subscriptions/${sub.id}/migrate`, { version: Number(f.version), timing: f.timing }), 'Migration scheduled / applied'); reload(); });
  bindForm('subscribeForm', async f => { await act(() => POST('/subscriptions', { customerId: id, planCode: f.plan, autoConvert: true }), 'Subscribed'); reload(); });
  on('pauseBtn', async () => { await act(() => POST(`/subscriptions/${sub.id}/pause`), 'Paused'); reload(); });
  on('resumeBtn', async () => { await act(() => POST(`/subscriptions/${sub.id}/resume`), 'Resumed'); reload(); });
  on('cancelEndBtn', async () => { await act(() => POST(`/subscriptions/${sub.id}/cancel?timing=PERIOD_END`), 'Will cancel at period end'); reload(); });
  on('cancelNowBtn', async () => { await act(() => POST(`/subscriptions/${sub.id}/cancel?timing=IMMEDIATE`), 'Canceled; the final prorated invoice is issued by the next billing run'); reload(); });
  bindForm('budgetForm', async f => { await act(() => PUT(`/customers/${encodeURIComponent(id)}/budget`, { amount: f.amount }), 'Budget set'); reload(); });
  bindForm('topUpForm', async f => { await act(() => POST(`/customers/${encodeURIComponent(id)}/credits`, { currency: cur, amount: f.amount, reason: 'prepaid top-up' }), 'Credit added'); reload(); });
}

// ================================================================== Subscriptions (FR4)
page('subscriptions', 'Subscriptions', async el => {
  const [subs, plans, customers, allVersions] = await Promise.all([GET('/subscriptions'), GET('/plans'), GET('/customers'), GET('/plan-versions')]);
  const label = id => { const p = allVersions.find(x => x.id === id); return p ? `${p.planCode} v${p.version}` : short(id); };
  el.innerHTML = `
    <div class="grid" style="grid-template-columns: 2fr 1fr">
      <div class="card"><h2>All subscriptions</h2><p class="help">FR4: trials convert or expire automatically; changes, pauses and cancellations are prorated. Click a row to manage it.</p>
        ${table([
          { label: 'Customer', html: s => `<b>${esc(s.customerId)}</b>` },
          { label: 'Plan', value: s => label(s.planVersionId) },
          { label: 'Status', html: s => badge(s.status) + (s.cancelAtPeriodEnd ? ' ' + badge('cancels at end', 'warn') : '') + (s.pendingPlanVersionId ? ' ' + badge('change at end', 'info') : '') },
          { label: 'Period', value: s => day(s.currentPeriodStart) + ' → ' + day(s.currentPeriodEnd) },
          { label: 'Trial end', value: s => s.trialEnd ? day(s.trialEnd) : '' },
          { label: 'Billing', html: s => s.billingActive ? badge('active', 'ok') : badge('off') },
        ], subs, { onRow: s => customerDrawer(s.customerId), empty: 'No subscriptions yet.' })}
      </div>
      <div class="card"><h2>New subscription</h2>
        <form class="f" id="subForm">
          <label>Customer<select name="customerId">${options(customers, c => c.id, c => c.id + ' · ' + c.name)}</select></label>
          <label>Plan<select name="plan">${options(plans, p => p.planCode, p => `${p.planName} v${p.version} · ${p.currency}${p.trialDays ? ' · ' + p.trialDays + '-day trial' : ''}`)}</select></label>
          <label>Start (empty = now)<input name="startAt" type="datetime-local"></label>
          <label><span><input type="checkbox" name="autoConvert" checked style="width:auto"> Convert automatically when the trial ends</span></label>
          <div><button>Create subscription</button></div>
        </form>
      </div>
    </div>`;
  bindForm('subForm', async f => {
    await act(() => POST('/subscriptions', { customerId: f.customerId, planCode: f.plan,
      startAt: f.startAt ? new Date(f.startAt + 'Z').toISOString() : null, autoConvert: !!f.autoConvert }), 'Subscription created');
    route();
  });
});

// ================================================================== Usage events (FR1)
page('events', 'Usage events', async el => {
  const [customers, metrics, recent] = await Promise.all([GET('/customers'), GET('/metrics'), GET('/events?limit=100')]);
  el.innerHTML = `
    <div class="grid g2">
      <div class="card"><h2>Send events <span class="right small muted">FR1 · POST /api/v1/events/batch</span></h2>
        <form class="f" id="evForm">
          <div class="row"><label>Customer<select name="customerId">${options(customers, c => c.id, c => c.id)}</select></label>
            <label>Metric<select name="metric">${options(metrics, m => m.code, m => m.code + ' (' + m.aggregation + ')')}</select></label></div>
          <div class="row"><label>Quantity<input name="quantity" type="number" step="any" value="100"></label>
            <label>How many events<input name="count" type="number" min="1" max="1000" value="10"></label>
            <label>Timestamp<select name="when"><option value="now">now (business time)</option><option value="late">late: 1 day before the current period started</option><option value="spread">spread over the last 7 days</option></select></label></div>
          <label>Properties (JSON)<input name="properties" value='{"region":"ap-south","endpoint":"/v1/chat","user_id":"u1"}'></label>
          <div class="actions"><button>Send batch</button><button type="button" class="secondary" id="resendBtn">Resend last batch (duplicates)</button></div>
        </form>
        <div id="evResult" style="margin-top:12px"></div>
        <div class="callout" style="margin-top:12px">Up to 1,000 events per request. Each event has an <b>idempotency key</b>: a resent event with the same key is ignored. Late events (up to 72 h after the period closed) are billed as adjustment lines on the next invoice; later ones are marked EXPIRED.</div>
      </div>
      <div class="card"><h2>Recent events <span class="right"><button class="small secondary" id="procBtn">Process queue now</button></span></h2>
        <p class="help">Status shows how each event was billed. The queue worker (every 2 s) feeds live spend and budget alerts.</p>
        ${table([
          { label: '#', key: 'id' }, { label: 'Customer', key: 'customerId' }, { label: 'Metric', key: 'metric' },
          { label: 'Qty', value: e => num(e.quantity), n: true }, { label: 'Occurred', value: e => dt(e.occurredAt) },
          { label: 'Billing', html: e => badge(e.billingStatus || 'UNBILLED') + (e.processed ? '' : ' ' + badge('queued', 'info')) },
          { label: 'Key', html: e => `<span class="small mono">${esc(e.idempotencyKey)}</span>` },
        ], recent, { empty: 'No events yet.' })}
      </div>
    </div>`;
  bindForm('evForm', async f => {
    const sub = (await GET('/customers/' + encodeURIComponent(f.customerId) + '/subscriptions'))[0];
    const n = Math.min(1000, Number(f.count || 1));
    const props = JSON.parse(f.properties || '{}');
    const now = new Date(nowIso());
    const events = [];
    for (let i = 0; i < n; i++) {
      let ts = now;
      if (f.when === 'late' && sub) ts = new Date(new Date(sub.currentPeriodStart).getTime() - 86400000 + i * 1000);
      if (f.when === 'spread') ts = new Date(now.getTime() - Math.random() * 7 * 86400000);
      events.push({ customerId: f.customerId, metric: f.metric, quantity: Number(f.quantity), timestamp: ts.toISOString(),
        idempotencyKey: 'ui-' + Date.now() + '-' + i, properties: props });
    }
    MF.state.lastBatch = events;
    const r = await act(() => POST('/events/batch', { events }));
    showResult(r);
  });
  on('resendBtn', async () => {
    if (!MF.state.lastBatch) return toast('Send a batch first', 'err');
    showResult(await act(() => POST('/events/batch', { events: MF.state.lastBatch })));
  });
  on('procBtn', async () => { await act(() => POST('/events/process-queue'), r => `Processed ${r.processed} events`); route(); });
  function showResult(r) {
    const kafka = r.transport === 'kafka';
    document.getElementById('evResult').innerHTML = `<div class="grid g3">
      ${kafka ? `<div class="kpi"><div class="label">Queued on Kafka</div><div class="value ok-text">${r.queued}</div><div class="sub">duplicates are dropped by the consumer</div></div>
      <div class="kpi"><div class="label">Transport</div><div class="value">Kafka</div></div>` :
      `<div class="kpi"><div class="label">Accepted</div><div class="value ok-text">${r.accepted}</div></div>
      <div class="kpi"><div class="label">Duplicates ignored</div><div class="value">${r.duplicates}</div></div>`}
      <div class="kpi"><div class="label">Rejected</div><div class="value ${r.rejected.length ? 'bad-text' : ''}">${r.rejected.length}</div></div></div>
      ${r.rejected.length ? table([{ label: '#', key: 'index' }, { label: 'Reason', key: 'reason' }], r.rejected.slice(0, 10)) : ''}`;
  }
});

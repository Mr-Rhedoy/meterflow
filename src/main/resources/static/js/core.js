/* MeterFlow console: shared helpers (API client, formatting, UI widgets, router). */
'use strict';

const MF = {
  routes: {},
  state: { clock: null, cache: {} },
};

// ------------------------------------------------------------------ API
function csrfToken() {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return m ? decodeURIComponent(m[1]) : '';
}

async function api(method, path, body) {
  const opts = { method, headers: {}, credentials: 'same-origin' };
  if (method !== 'GET') opts.headers['X-XSRF-TOKEN'] = csrfToken();
  if (body !== undefined) {
    opts.headers['Content-Type'] = 'application/json';
    opts.body = JSON.stringify(body);
  }
  const res = await fetch('/api/v1' + path, opts);
  if (res.status === 401) { location.href = '/login.html'; throw new Error('Please sign in'); }
  if (res.status === 403) throw new Error('You do not have permission for this action');
  if ([502, 503, 504].includes(res.status)) throw new Error('The server is waking up (free hosting sleeps when idle). Try again in a minute.');
  const text = await res.text();
  let data = null;
  if (text) {
    try { data = JSON.parse(text); } catch (e) { data = text; }
  }
  if (!res.ok) {
    const msg = (data && data.message) || res.statusText || ('HTTP ' + res.status);
    throw new Error(msg);
  }
  return data;
}
const GET = p => api('GET', p);
const POST = (p, b) => api('POST', p, b === undefined ? {} : b);
const PUT = (p, b) => api('PUT', p, b);

// ------------------------------------------------------------------ formatting
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const money = (v, cur) => v == null ? '–' : (cur ? cur + ' ' : '') + Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const num = v => v == null ? '–' : Number(v).toLocaleString('en-US', { maximumFractionDigits: 6 });
const dt = v => v ? new Date(v).toISOString().replace('T', ' ').slice(0, 16) + ' UTC' : '–';
const day = v => v ? new Date(v).toISOString().slice(0, 10) : '–';
const short = id => id ? String(id).slice(0, 8) : '–';
function badge(text, kind) {
  const map = {
    ACTIVE: 'ok', PAID: 'ok', COMPLETED: 'ok', DELIVERED: 'ok', BILLED: 'ok', RESOLVED: 'ok',
    TRIALING: 'info', DRAFT: 'info', PENDING: 'info', STARTED: 'info', ADJUSTMENT: 'info', USAGE: 'info',
    PAUSED: 'warn', FINALISED: 'warn', DUNNING: 'warn', RETRYING: 'warn', PAST_DUE: 'warn', UNBILLED: 'warn', MINIMUM: 'warn',
    CANCELED: 'bad', EXPIRED: 'bad', FAILED: 'bad', SUSPENDED: 'bad', VOID: 'bad', UNBILLABLE: 'bad',
    FIXED: 'brand', INFO: '',
  };
  return `<span class="badge ${kind ?? map[text] ?? ''}">${esc(text)}</span>`;
}

// ------------------------------------------------------------------ UI widgets
function toast(msg, kind) {
  const el = document.createElement('div');
  el.className = 'toast ' + (kind || '');
  el.textContent = msg;
  document.querySelector('.toast-wrap').appendChild(el);
  setTimeout(() => el.remove(), kind === 'err' ? 7000 : 3500);
}

/** Runs an async action from a button, shows errors as toasts. */
async function act(fn, okMsg) {
  try {
    const r = await fn();
    if (okMsg) toast(typeof okMsg === 'function' ? okMsg(r) : okMsg, 'ok');
    return r;
  } catch (e) {
    toast(e.message, 'err');
    throw e;
  }
}

function table(columns, rows, opts = {}) {
  if (!rows || rows.length === 0) return `<div class="empty">${esc(opts.empty || 'Nothing here yet.')}</div>`;
  const head = columns.map(c => `<th class="${c.n ? 'n' : ''}">${esc(c.label)}</th>`).join('');
  const body = rows.map((r, i) => `<tr class="${opts.onRow ? 'click' : ''}" data-i="${i}">` +
    columns.map(c => `<td class="${c.n ? 'n' : ''}">${c.html ? c.html(r) : esc(c.value ? c.value(r) : r[c.key])}</td>`).join('') + '</tr>').join('');
  const id = 't' + Math.random().toString(36).slice(2);
  if (opts.onRow) setTimeout(() => {
    const t = document.getElementById(id);
    if (t) t.querySelectorAll('tr[data-i]').forEach(tr => tr.onclick = ev => {
      if (ev.target.closest('button,a,input,select')) return;
      opts.onRow(rows[Number(tr.dataset.i)]);
    });
  });
  return `<div class="table-wrap"><table id="${id}"><thead><tr>${head}</tr></thead><tbody>${body}</tbody></table></div>`;
}

function formData(form) {
  const o = {};
  new FormData(form).forEach((v, k) => { o[k] = v; });
  return o;
}

function bindForm(id, handler) {
  const f = document.getElementById(id);
  if (!f) return;
  f.onsubmit = async e => {
    e.preventDefault();
    const btn = f.querySelector('button[type=submit],button:not([type])');
    if (btn) btn.disabled = true;
    try { await handler(formData(f), f); } catch (err) { /* toast already shown */ } finally { if (btn) btn.disabled = false; }
  };
}

function on(id, fn) {
  const el = document.getElementById(id);
  if (el) el.onclick = async e => {
    e.preventDefault();
    el.disabled = true;
    try { await fn(e); } catch (err) { /* shown */ } finally { el.disabled = false; }
  };
}

function options(list, valueFn, labelFn, selected) {
  return list.map(x => {
    const v = valueFn(x);
    return `<option value="${esc(v)}" ${v === selected ? 'selected' : ''}>${esc(labelFn(x))}</option>`;
  }).join('');
}

/** Tiny bar chart in SVG. data: [{label, value}] */
function barChart(data, opts = {}) {
  if (!data || data.length === 0) return '<div class="empty">No data yet.</div>';
  const w = 600, h = 180, pad = 24, max = Math.max(...data.map(d => Number(d.value) || 0), 1);
  const bw = (w - pad * 2) / data.length;
  const bars = data.map((d, i) => {
    const bh = (Number(d.value) || 0) / max * (h - pad * 2);
    const x = pad + i * bw + 2, y = h - pad - bh;
    const lbl = data.length <= 16 || i % Math.ceil(data.length / 12) === 0 ? `<text x="${x + bw / 2 - 2}" y="${h - 8}" text-anchor="middle">${esc(d.label)}</text>` : '';
    return `<rect x="${x}" y="${y}" width="${Math.max(2, bw - 4)}" height="${bh}" rx="3" fill="${opts.color || '#14b8a6'}"><title>${esc(d.label)}: ${esc(d.value)}</title></rect>${lbl}`;
  }).join('');
  return `<svg class="chart" viewBox="0 0 ${w} ${h}" preserveAspectRatio="none"><line x1="${pad}" x2="${w - pad}" y1="${h - pad}" y2="${h - pad}" stroke="#e2e8f0"/>${bars}<text x="${pad}" y="12">${esc(opts.title || '')} max ${esc(num(max))}</text></svg>`;
}

// ------------------------------------------------------------------ drawer
function openDrawer(title, html, actionsHtml) {
  document.querySelector('.drawer header h3').innerHTML = title;
  document.querySelector('.drawer header .actions').innerHTML = actionsHtml || '';
  document.querySelector('.drawer .body').innerHTML = html;
  document.querySelector('.drawer').classList.add('open');
  document.querySelector('.drawer-bg').classList.add('open');
}
function closeDrawer() {
  document.querySelector('.drawer').classList.remove('open');
  document.querySelector('.drawer-bg').classList.remove('open');
}
function setDrawerBody(html) {
  document.querySelector('.drawer .body').innerHTML = html;
}

// ------------------------------------------------------------------ clock
async function refreshClock() {
  try {
    const c = await GET('/clock');
    MF.state.clock = c;
    const off = Number(c.offsetSeconds);
    const offTxt = off ? ` <span class="offset">(+${(off / 86400).toFixed(off % 86400 ? 2 : 0)} days)</span>` : '';
    document.getElementById('clock').innerHTML =
      `<span class="muted small">Business time</span> <b>${dt(c.now)}</b>${offTxt}` +
      (c.adjustable ? ` <button class="small secondary" data-adv="0.0417">+1h</button><button class="small secondary" data-adv="1">+1d</button>` +
        `<button class="small secondary" data-adv="7">+7d</button><button class="small secondary" data-adv="30">+30d</button>` +
        `<button class="small secondary" id="clockReset" title="Back to real time">Reset</button>` : '');
    document.querySelectorAll('[data-adv]').forEach(b => b.onclick = async () => {
      const d = Number(b.dataset.adv);
      await act(() => POST('/clock/advance', d < 1 ? { hours: 1 } : { days: d }), 'Business time moved forward');
      await refreshClock();
      route();
    });
    on('clockReset', async () => { await act(() => POST('/clock/reset'), 'Back to real time'); await refreshClock(); route(); });
  } catch (e) { /* ignore */ }
}
const nowIso = () => (MF.state.clock ? new Date(MF.state.clock.now) : new Date()).toISOString();

// ------------------------------------------------------------------ router
function page(name, title, render) {
  MF.routes[name] = { title, render };
}

async function route() {
  const hash = location.hash.replace(/^#\/?/, '') || 'dashboard';
  const [name, ...rest] = hash.split('/');
  const r = MF.routes[name] || MF.routes.dashboard;
  document.querySelectorAll('a.nav').forEach(a => a.classList.toggle('active', a.getAttribute('href') === '#' + name));
  document.getElementById('title').textContent = r.title;
  const el = document.getElementById('content');
  el.innerHTML = '<div class="empty">Loading…</div>';
  try {
    await r.render(el, rest.map(decodeURIComponent));
  } catch (e) {
    el.innerHTML = `<div class="card"><b class="bad-text">Could not load this page:</b> ${esc(e.message)}</div>`;
  }
}

window.addEventListener('hashchange', route);
/** Signs out (POST /logout with the CSRF token). */
function logout() {
  const f = document.createElement('form');
  f.method = 'POST'; f.action = '/logout';
  const i = document.createElement('input'); i.type = 'hidden'; i.name = '_csrf'; i.value = csrfToken();
  f.appendChild(i); document.body.appendChild(f); f.submit();
}

window.addEventListener('DOMContentLoaded', async () => {
  document.querySelector('.drawer-bg').onclick = closeDrawer;
  document.getElementById('drawerClose').onclick = closeDrawer;
  const me = await GET('/me');
  MF.state.me = me;
  if (me.role === 'CUSTOMER') { location.replace('/portal.html'); return; }
  const box = document.getElementById('userBox');
  if (box) {
    box.innerHTML = `<div class="who"><span class="avatar">${esc((me.displayName || me.username)[0].toUpperCase())}</span>
      <div><b>${esc(me.displayName || me.username)}</b><div class="small">${esc(me.username)} · operator</div></div></div>
      ${me.securityEnabled === false ? '<div class="small">login disabled</div>' : '<button class="small secondary" id="logoutBtn">Sign out</button>'}`;
    on('logoutBtn', logout);
  }
  await refreshClock();
  setInterval(refreshClock, 30000);
  route();
});

/* Helpers for the public login and sign-up pages. */
'use strict';
function csrfToken() {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return m ? decodeURIComponent(m[1]) : '';
}
const $ = id => document.getElementById(id);
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
async function getJson(path) {
  const r = await fetch(path, { credentials: 'same-origin' });
  if (!r.ok) throw new Error(r.statusText);
  return r.json();
}
/** Signs in by posting the login form (the server redirects to the console or the portal). */
async function submitLogin(username, password) {
  await ensureCsrf();
  const f = document.createElement('form');
  f.method = 'POST'; f.action = '/login';
  for (const [k, v] of Object.entries({ username, password, _csrf: csrfToken() })) {
    const i = document.createElement('input'); i.type = 'hidden'; i.name = k; i.value = v; f.appendChild(i);
  }
  document.body.appendChild(f); f.submit();
}

/** Static hosting (Netlify): the CSRF cookie comes from the backend, so make sure we have it. */
async function ensureCsrf() {
  if (csrfToken()) return csrfToken();
  await fetch('/api/v1/auth/info', { credentials: 'same-origin' }).catch(() => {});
  return csrfToken();
}

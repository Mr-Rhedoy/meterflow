/* Users & access: operator and customer logins. */
'use strict';

page('users', 'Users & access', async el => {
  const [users, customers] = await Promise.all([GET('/users'), GET('/customers')]);
  const me = MF.state.me || {};
  el.innerHTML = `
    <div class="grid" style="grid-template-columns: 2fr 1fr">
      <div class="card"><h2>Accounts</h2>
        <p class="help"><b>ADMIN</b> accounts use this console. <b>CUSTOMER</b> accounts sign in to the customer portal and can only see their own customer's spend, budget, invoices, payments and messages. Customers can also sign themselves up on the login page.</p>
        ${table([
          { label: 'User', html: u => `<b>${esc(u.username)}</b><div class="small muted">${esc(u.displayName || '')}</div>` },
          { label: 'Role', html: u => badge(u.role, u.role === 'ADMIN' ? 'brand' : 'info') },
          { label: 'Customer', value: u => u.customerId || '–' },
          { label: 'Status', html: u => u.enabled ? badge('ACTIVE') : badge('disabled', 'bad') },
          { label: 'Last sign-in', value: u => u.lastLoginAt ? dt(u.lastLoginAt) : 'never' },
          { label: '', html: u => `<div class="actions">
              ${u.username === me.username ? '<span class="small muted">you</span>' :
                `<button class="small secondary" data-toggle="${esc(u.username)}" data-on="${!u.enabled}">${u.enabled ? 'Disable' : 'Enable'}</button>`}
              <button class="small secondary" data-pw="${esc(u.username)}">Reset password</button></div>` },
        ], users, { empty: 'No accounts.' })}
      </div>
      <div class="card"><h2>New account</h2>
        <form class="f" id="userForm">
          <div class="row"><label>Username<input name="username" required pattern="[a-z0-9][a-z0-9_-]{2,31}"></label>
            <label>Password<input name="password" type="password" minlength="6" required></label></div>
          <label>Display name<input name="displayName"></label>
          <label>Role<select name="role" id="roleSel"><option value="CUSTOMER">CUSTOMER (portal)</option><option value="ADMIN">ADMIN (console)</option></select></label>
          <label id="custLbl">Customer<select name="customerId">${options(customers, c => c.id, c => c.id + ' · ' + c.name)}</select></label>
          <div><button>Create account</button></div>
        </form>
      </div>
    </div>`;
  const syncRole = () => { document.getElementById('custLbl').style.display = document.getElementById('roleSel').value === 'CUSTOMER' ? '' : 'none'; };
  document.getElementById('roleSel').onchange = syncRole; syncRole();
  bindForm('userForm', async f => {
    if (f.role === 'ADMIN') delete f.customerId;
    await act(() => POST('/users', f), 'Account created');
    route();
  });
  el.querySelectorAll('[data-toggle]').forEach(b => b.onclick = async () => {
    await act(() => PUT(`/users/${encodeURIComponent(b.dataset.toggle)}/enabled?value=${b.dataset.on}`), 'Saved');
    route();
  });
  el.querySelectorAll('[data-pw]').forEach(b => b.onclick = () => {
    openDrawer(`Reset password: <b>${esc(b.dataset.pw)}</b>`, `<div class="card"><form class="f" id="pwForm">
      <label>New password<input name="password" type="password" minlength="6" required></label><div><button>Save</button></div></form></div>`);
    bindForm('pwForm', async f => { await act(() => PUT(`/users/${encodeURIComponent(b.dataset.pw)}/password`, f), 'Password changed'); closeDrawer(); });
  });
});

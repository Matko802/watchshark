function materialReady() {
  try {
    if (!window.customElements) return Promise.resolve();
    const tags = ['md-tabs', 'md-outlined-text-field', 'md-outlined-select', 'md-dialog', 'md-list-item', 'md-switch', 'md-checkbox'];
    if (tags.every((t) => customElements.get(t))) return Promise.resolve();
    const all = Promise.all(tags.map((t) => customElements.whenDefined(t))).then(() => {});
    const wait = new Promise((res) => setTimeout(res, 4000));
    return Promise.race([all, wait]);
  } catch { return Promise.resolve(); }
}
async function me() {
  try {
    const r = await fetch('/api/me', { credentials: 'include' });
    return (await r.json()).user;
  } catch { return null; }
}
function isAdminView(u) {
  return !!u && !!u.admin && localStorage.getItem('ws_adminview') !== '0';
}
async function refreshAuth() {
  await materialReady();
  const u = await me();
  document.querySelectorAll('[data-auth]').forEach((el) => {
    const mode = el.dataset.auth;
    el.style.display = (mode === 'in' ? !!u : (mode === 'out' ? !u : true)) ? '' : 'none';
  });
  document.querySelectorAll('[data-admin]').forEach((el) => {
    el.style.display = isAdminView(u) ? '' : 'none';
  });
  const lbl = document.getElementById('whoami');
  if (lbl) lbl.innerHTML = u ? `<a class="who" href="/channel?user=${esc(u.username)}">${avatarHtml(u.avatar, 'pfp-sm')}<span>@${esc(u.username)}</span></a>` : '';
  checkBanStatus(u);
  maybeWelcome(u);
  return u;
}
function maybeWelcome(u) {
  try {
    if (u) { localStorage.setItem('ws_welcomed', '1'); }
  } catch {}
  if (window.__wsWelcomeChecked) return;
  window.__wsWelcomeChecked = true;
  const p = location.pathname;
  if (u) {
    if (p === '/welcome' && !new URLSearchParams(location.search).has('force')) location.replace('/');
    return;
  }
  if (p !== '/') return;
  let seen = '0';
  try { seen = localStorage.getItem('ws_welcomed') || '0'; } catch {}
  if (seen !== '1') location.replace('/welcome');
}
function avatarHtml(file, cls) {
  if (!file) return `<md-icon class="${cls}">account_circle</md-icon>`;
  if (file.endsWith('.webm')) return `<video class="${cls}" src="${file}" autoplay loop muted playsinline></video>`;
  return `<img class="${cls}" src="${file}" alt="">`;
}
function statusDot(online) {
  return `<span class="onlinedot${online ? ' on' : ''}"></span>`;
}
function avatarStatusHtml(avatar, cls, online) {
  return `<span class="avwrap">${avatarHtml(avatar, cls)}${statusDot(online)}</span>`;
}
async function doLogout() {
  await fetch('/api/auth/logout', { method: 'POST', credentials: 'include' });
  location.reload();
}
function openAuth(tab = 'login') {
  const d = document.getElementById('authDialog');
  if (!d) return;
  d.show();
  switchAuth(tab);
}
function currentMode() {
  return document.getElementById('loginPane').style.display === 'none' ? 'signup' : 'login';
}
function switchAuth(tab) {
  const login = tab === 'login';
  document.getElementById('loginPane').style.display = login ? '' : 'none';
  const sp = document.getElementById('signupPane');
  if (sp) sp.style.display = login ? 'none' : '';
  const cw = document.getElementById('login-code-wrap');
  if (cw) cw.style.display = 'none';
  const ce = document.getElementById('login-code');
  if (ce) ce.value = '';
  const ae = document.getElementById('auth-err');
  if (ae) ae.textContent = '';
  const sw = document.getElementById('auth-switch');
  const go = document.getElementById('auth-go');
  const isWelcome = !!document.getElementById('wFromDialog');
  if (sw) sw.textContent = login ? 'Create account' : 'Log in';
  if (sw) sw.style.display = (!login && isWelcome) ? 'none' : '';
  if (go) {
    go.style.display = (!login && isWelcome) ? 'none' : '';
    go.textContent = login ? 'Log in' : 'Create account';
  }
}
function toggleAuth() {
  switchAuth(currentMode() === 'login' ? 'signup' : 'login');
}
function submitForm(id) {
  const f = document.getElementById(id);
  if (!f) return false;
  if (typeof f.requestSubmit === 'function') { f.requestSubmit(); return true; }
  f.dispatchEvent(new Event('submit', { cancelable: true }));
  return true;
}
function authGo() {
  if (authBusy) return;
  if (currentMode() === 'login') doLogin();
  else if (document.getElementById('wFromDialog')) document.getElementById('wFromDialog').click();
  else doSignup();
}
function closeAuth() { document.getElementById('authDialog').close(); }
let authBusy = false;
async function storeCred(id, pw) {
  try {
    if (window.PasswordCredential && navigator.credentials && navigator.credentials.store) {
      await navigator.credentials.store(new PasswordCredential({ id: String(id), password: String(pw) }));
    }
  } catch { }
}
function submitLogin(e) { if (e) e.preventDefault(); doLogin(); return false; }
function submitSignup(e) { if (e) e.preventDefault(); doSignup(); return false; }
function submitChangePw(e) { if (e) e.preventDefault(); doChangePw(); return false; }
async function doLogin() {
  if (authBusy) return;
  authBusy = true;
  const errEl = document.getElementById('auth-err');
  if (errEl) errEl.textContent = '';
  const codeWrap = document.getElementById('login-code-wrap');
  const codeEl = document.getElementById('login-code');
  const codeShown = !!(codeWrap && codeWrap.style.display !== 'none');
  const codeVal = codeShown && codeEl ? String(codeEl.value || '').trim() : '';
  const body = {
    login: document.getElementById('login-id').value,
    password: document.getElementById('login-pw').value,
  };
  if (codeVal) body.code = codeVal;
  let r;
  let j = {};
  try {
    r = await fetch('/api/auth/login', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      credentials: 'include', body: JSON.stringify(body),
    });
    try { j = await r.json(); } catch {}
  } catch {
    if (errEl) errEl.textContent = 'Network error — try again.';
    authBusy = false;
    return;
  }
  if (!r.ok) {
    if (j && j.totp_required) {
      if (codeWrap) codeWrap.style.display = '';
      if (errEl) errEl.textContent = codeVal ? (j.error || 'Invalid authenticator code') : 'Enter the 6-digit code from your authenticator app.';
      if (codeEl) {
        if (codeVal) codeEl.value = '';
        setTimeout(() => { try { codeEl.focus(); } catch {} }, 60);
      }
      authBusy = false;
      return;
    }
    if (errEl) errEl.textContent = j.error || 'Login failed';
    authBusy = false;
    return;
  }
  await storeCred(body.login, body.password);
  if (codeEl) codeEl.value = '';
  if (codeWrap) codeWrap.style.display = 'none';
  if (j.user && j.user.totp_enabled === false) {
    try { document.getElementById('authDialog').close(); } catch {}
    authBusy = false;
    await promptTotpSetup({ allowSkip: true, onDone: () => location.reload(), onSkip: () => location.reload() });
    return;
  }
  location.reload();
}
async function doSignup() {
  if (authBusy) return;
  authBusy = true;
  const body = {
    username: document.getElementById('su-name').value,
    password: document.getElementById('su-pw').value,
  };
  const r = await fetch('/api/auth/signup', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    credentials: 'include', body: JSON.stringify(body),
  });
  const j = await r.json();
  if (!r.ok) { document.getElementById('auth-err').textContent = j.error || 'Signup failed'; authBusy = false; return; }
  await storeCred(body.username, body.password);
  if (j.totp_secret) {
    try { document.getElementById('authDialog').close(); } catch {}
    showTotpSetupOverlay(j, { onDone: () => location.reload() });
    authBusy = false;
    return;
  }
  location.reload();
}
async function copyText(text) {
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {}
  try {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.style.cssText = 'position:fixed;left:-9999px;top:0';
    document.body.appendChild(ta);
    ta.select();
    const ok = document.execCommand('copy');
    ta.remove();
    return ok;
  } catch { return false; }
}
function downloadText(name, text) {
  let fileName = String(name || 'download.txt');
  if (!/\.txt$/i.test(fileName)) fileName += '.txt';
  const content = String(text ?? '');
  function clickAnchor(href, revoke) {
    const a = document.createElement('a');
    a.href = href;
    a.download = fileName;
    a.rel = 'noopener';
    a.style.display = 'none';
    a.addEventListener('click', (ev) => { ev.stopPropagation(); });
    document.body.appendChild(a);
    a.click();
    a.remove();
    if (revoke) setTimeout(() => { try { revoke(); } catch {} }, 60000);
  }
  try {
    const blob = new Blob([content], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    clickAnchor(url, () => URL.revokeObjectURL(url));
    return true;
  } catch {}
  try {
    clickAnchor('data:text/plain;charset=utf-8,' + encodeURIComponent(content), null);
    return true;
  } catch {}
  try {
    window.open('data:text/plain;charset=utf-8,' + encodeURIComponent(content), '_blank');
  } catch {}
  return false;
}
async function promptTotpSetup(opts) {
  opts = opts || {};
  try {
    const r = await fetch('/api/auth/totp/setup', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      credentials: 'include', body: '{}',
    });
    const j = await r.json();
    if (!r.ok) {
      const msg = j.error || 'Could not start authenticator setup';
      if (opts.onError) opts.onError(msg);
      else alert(msg);
      if (opts.onSkip) opts.onSkip();
      return;
    }
    showTotpSetupOverlay(j, opts);
  } catch {
    if (opts.onSkip) opts.onSkip();
  }
}
function showTotpSetupOverlay(data, opts) {
  opts = opts || {};
  const codes = data.recovery_codes || [];
  const hasSecret = !!(data.totp_secret);
  const old = document.getElementById('wsTotpDialog');
  if (old) old.remove();
  const dlg = document.createElement('md-dialog');
  dlg.id = 'wsTotpDialog';
  dlg.className = 'totp-dialog';
  document.body.appendChild(dlg);
  function closeDlg() {
    try { dlg.close(); } catch {}
    dlg.remove();
  }
  function renderRecoveryStep() {
    const codeText = codes.join('\n');
    const recTag = hasSecret ? 'Step 2 of 2' : 'Backup codes';
    dlg.innerHTML = `
      <div slot="headline">Save your recovery codes</div>
      <div slot="content">
        <span class="step-tag">${recTag}</span>
        <p class="muted">These <b>8 one-time codes</b> are your backup if you lose access to your authenticator app. Each code works once. Store them somewhere safe — they will not be shown again.</p>
        <ol class="rec-codes">${codes.map((c) => `<li><code>${esc(c)}</code></li>`).join('')}</ol>
        <div class="row">
          <md-outlined-button id="recCopy"><md-icon slot="icon">content_copy</md-icon>Copy codes</md-outlined-button>
          <md-outlined-button id="recDownload"><md-icon slot="icon">download</md-icon>Download .txt</md-outlined-button>
        </div>
        <p id="recHint" class="muted small">You can also view them again after setup.</p>
      </div>
      <div slot="actions">
        <md-filled-button id="totpDone">I saved my codes — continue</md-filled-button>
      </div>`;
    dlg.querySelector('#recCopy').addEventListener('click', async () => {
      const ok = await copyText(codeText);
      const h = dlg.querySelector('#recHint');
      if (h) h.textContent = ok ? 'Copied to clipboard.' : 'Copy failed — select the codes manually.';
    });
    dlg.querySelector('#recDownload').addEventListener('click', () => {
      downloadText('watchshark-recovery-codes.txt', 'WatchShark recovery codes\nEach code can be used once.\n\n' + codeText + '\n');
      const h = dlg.querySelector('#recHint');
      if (h) h.textContent = 'Downloaded watchshark-recovery-codes.txt';
    });
    dlg.querySelector('#totpDone').addEventListener('click', () => {
      closeDlg();
      if (opts.onDone) opts.onDone();
    });
  }
  if (!hasSecret) {
    renderRecoveryStep();
    try { dlg.show(); } catch {}
    return;
  }
  const qr = data.totp_qr || '';
  dlg.innerHTML = `
    <div slot="headline">Set up your authenticator app</div>
    <div slot="content">
      <span class="step-tag">Step 1 of 2</span>
      <p class="muted">Open an authenticator app (Google Authenticator, Ente Auth, Aegis, Microsoft Authenticator) and scan this QR code. It will start showing a 6-digit code that changes every 30 seconds.</p>
      ${qr ? `<div class="totp-qr">${qr}</div>` : ''}
      <details class="totp-details">
        <summary>Can't scan the QR code?</summary>
        <p class="muted">Enter this setup key manually in your app:</p>
        <div class="totp-secret-row">
          <code class="totp-secret">${esc(data.totp_secret)}</code>
          <md-text-button id="secCopy">Copy</md-text-button>
        </div>
        ${data.totp_uri ? `<p class="muted">On your phone you can also <a class="link" href="${esc(data.totp_uri)}">open this setup link</a>.</p>` : ''}
      </details>
      <md-outlined-text-field id="totp-wizard-code" label="6-digit code from your app" class="field" inputmode="numeric" maxlength="6" autocomplete="one-time-code"></md-outlined-text-field>
      <p id="totp-wizard-err" class="form-error"></p>
    </div>
    <div slot="actions">
      ${opts.allowSkip ? '<md-text-button id="totpSkip">Skip for now</md-text-button>' : ''}
      <md-filled-button id="totpVerify">Verify &amp; enable</md-filled-button>
    </div>`;
  try { dlg.show(); } catch {}
  const input = dlg.querySelector('#totp-wizard-code');
  const err = dlg.querySelector('#totp-wizard-err');
  const verifyBtn = dlg.querySelector('#totpVerify');
  const secCopy = dlg.querySelector('#secCopy');
  if (secCopy) secCopy.addEventListener('click', async () => {
    const ok = await copyText(data.totp_secret || '');
    secCopy.textContent = ok ? 'Copied' : 'Copy failed';
  });
  if (opts.allowSkip) dlg.querySelector('#totpSkip').addEventListener('click', () => {
    closeDlg();
    if (opts.onSkip) opts.onSkip();
  });
  async function verify() {
    const code = String(input.value || '').replace(/[^0-9]/g, '');
    if (code.length !== 6) { err.textContent = 'Enter the 6-digit code from your authenticator app.'; try { input.focus(); } catch {} return; }
    verifyBtn.disabled = true;
    err.textContent = '';
    try {
      const r = await fetch('/api/auth/totp/enable', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        credentials: 'include', body: JSON.stringify({ code }),
      });
      const j = await r.json();
      if (!r.ok) {
        err.textContent = j.error || 'Invalid code. Check your app and try again.';
        input.value = '';
        try { input.focus(); } catch {}
        return;
      }
      renderRecoveryStep();
    } catch {
      err.textContent = 'Network error — try again.';
    } finally {
      verifyBtn.disabled = false;
    }
  }
  verifyBtn.addEventListener('click', verify);
  input.addEventListener('keydown', (e) => { if (e.key === 'Enter') verify(); });
  input.addEventListener('input', () => { input.value = String(input.value || '').replace(/[^0-9]/g, '').slice(0, 6); });
  setTimeout(() => { try { input.focus(); } catch {} }, 80);
}
function bindAuthEnter() {
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' || e.isComposing) return;
    const host = e.target && e.target.closest ? e.target.closest('md-outlined-text-field, md-filled-text-field') : null;
    const id = (host && host.id) || (e.target && e.target.id);
    if (id === 'login-id' || id === 'login-pw' || id === 'login-code') {
      e.preventDefault();
      authGo();
    } else if (id === 'forgot-username' || id === 'forgot-code' || id === 'forgot-pw' || id === 'forgot-pw2') {
      e.preventDefault();
      doForgot();
    }
  });
}
bindAuthEnter();
const Pjax = {
  cleanups: [],
  on(t, ev, fn, opt) {
    t.addEventListener(ev, fn, opt);
    this.cleanups.push(() => { try { t.removeEventListener(ev, fn, opt); } catch {} });
  },
  timeout(fn, ms) {
    const id = setTimeout(fn, ms);
    this.cleanups.push(() => clearTimeout(id));
    return id;
  },
  cleanup() {
    while (this.cleanups.length) {
      try { this.cleanups.pop()(); } catch {}
    }
  }
};
let pjaxBusy = false;
function pjaxAppJs(doc) {
  const s = doc.querySelector('script[src*="/app.js"]');
  return s ? s.getAttribute('src') : '';
}
function currentAppJs() {
  const s = document.querySelector('script[src*="/app.js"]');
  return s ? s.getAttribute('src') : '';
}
async function pjaxHead(doc) {
  const loads = [];
  doc.querySelectorAll('head script[src]').forEach((s) => {
    const src = s.getAttribute('src');
    if (src && !document.querySelector('head script[src="' + src + '"]')) {
      loads.push(new Promise((res) => {
        const el = document.createElement('script');
        el.src = src;
        el.async = false;
        el.onload = res;
        el.onerror = res;
        document.head.appendChild(el);
      }));
    }
  });
  doc.querySelectorAll('head link[rel="stylesheet"]').forEach((l) => {
    const href = l.getAttribute('href');
    if (href && !document.querySelector('head link[href="' + href + '"]')) {
      const el = document.createElement('link');
      el.rel = 'stylesheet';
      el.href = href;
      loads.push(new Promise((res) => {
        el.onload = res;
        el.onerror = res;
      }));
      document.head.appendChild(el);
    }
  });
  try {
    document.querySelectorAll('head style[data-pjax-style]').forEach((el) => el.remove());
  } catch {}
  doc.querySelectorAll('head style').forEach((s) => {
    try {
      const el = document.createElement('style');
      el.setAttribute('data-pjax-style', '1');
      el.textContent = s.textContent;
      document.head.appendChild(el);
    } catch {}
  });
  await Promise.all(loads);
}
async function pjaxSwap(url, push) {
  if (pjaxBusy) { location.href = url; return false; }
  pjaxBusy = true;
  pjaxBar(true);
  try {
    let html;
    try {
      const r = await fetch(url, { headers: { 'X-Requested-With': 'fetch' } });
      const ct = r.headers.get('Content-Type') || '';
      if (!r.ok || !ct.includes('text/html')) throw 0;
      html = await r.text();
    } catch { location.href = url; return false; }
    const doc = new DOMParser().parseFromString(html, 'text/html');
    const codes = [];
    doc.querySelectorAll('body script:not([src])').forEach((s) => codes.push(s.textContent));
    if (doc.body.getAttribute('data-pjax') !== '1' || !codes.length || pjaxAppJs(doc) !== currentAppJs()) {
      location.href = url;
      return false;
    }
    try { history.replaceState({ url: location.href, scroll: window.scrollY }, ''); } catch {}
    if (push) {
      try { history.pushState({ url, scroll: 0 }, '', url); } catch { location.href = url; return false; }
      window.scrollTo(0, 0);
    }
    try { if (typeof window.__destroy === 'function') window.__destroy(); } catch {}
    Pjax.cleanup();
    await pjaxHead(doc);
    try {
      document.querySelectorAll('video').forEach((v) => { try { v.pause(); v.removeAttribute('src'); v.load(); } catch {} });
    } catch {}
    delete window.__boot;
    delete window.__destroy;
    document.title = doc.title;
    document.body.className = doc.body.className;
    document.body.innerHTML = doc.body.innerHTML;
    hideBoot();
    applyBlurPref();
    ensureSidebar();
    await refreshAuth();
    initBell();
    for (const code of codes) {
      const el = document.createElement('script');
      el.textContent = code;
      document.body.appendChild(el);
      el.remove();
    }
    try {
      if (!vendorComponentsOk()) setTimeout(ensureVendor, 1500);
    } catch {}
    return true;
  } finally {
    pjaxBusy = false;
    pjaxBar(false);
  }
}
function hideBoot() {
  const b = document.getElementById('bootloader');
  if (b) b.remove();
}
function blurDisabled() {
  try {
    if (localStorage.getItem('ws_blur') === '0') return true;
  } catch {}
  try {
    if (window.matchMedia && window.matchMedia('(prefers-reduced-transparency: reduce)').matches) return true;
  } catch {}
  return false;
}
function applyBlurPref() {
  try {
    document.body.classList.toggle('no-blur', blurDisabled());
  } catch {}
  updateDynamicBlur();
}
let __blurTick = false;
function updateDynamicBlur() {
  try {
    const root = document.documentElement;
    if (!root || blurDisabled()) {
      if (root) { root.style.removeProperty('--ws-topblur'); root.style.removeProperty('--ws-topbg'); }
      return;
    }
    const y = Math.max(0, window.scrollY || 0);
    const t = Math.min(1, y / 120);
    const blur = (4 + 16 * t).toFixed(1) + 'px';
    const bg = (0.25 + 0.40 * t).toFixed(3);
    root.style.setProperty('--ws-topblur', blur);
    root.style.setProperty('--ws-topbg', bg);
  } catch {}
}
function __onBlurScroll() {
  if (__blurTick) return;
  __blurTick = true;
  requestAnimationFrame(() => { __blurTick = false; updateDynamicBlur(); });
}
try {
  if (!window.__wsBlurBound) {
    window.__wsBlurBound = true;
    window.addEventListener('scroll', __onBlurScroll, { passive: true });
    window.addEventListener('resize', __onBlurScroll, { passive: true });
    window.addEventListener('storage', (e) => {
      if (e && (e.key === 'ws_blur' || e.key === null)) applyBlurPref();
    });
  }
} catch {}
applyBlurPref();
updateDynamicBlur();
function themePref() {
  try {
    const v = localStorage.getItem('ws_theme');
    if (v === 'dark' || v === 'light') return v;
  } catch {}
  return 'auto';
}
function themeResolve() {
  const p = themePref();
  if (p !== 'auto') return p;
  try {
    if (window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches) return 'light';
  } catch {}
  return 'dark';
}
function applyThemePref() {
  try {
    document.documentElement.dataset.theme = themeResolve();
  } catch {}
}
function setThemePref(v) {
  try {
    if (v === 'dark' || v === 'light') localStorage.setItem('ws_theme', v);
    else localStorage.removeItem('ws_theme');
  } catch {}
  applyThemePref();
}
try {
  if (!window.__wsThemeBound) {
    window.__wsThemeBound = true;
    window.addEventListener('storage', (e) => {
      if (e && (e.key === 'ws_theme' || e.key === null)) applyThemePref();
    });
    if (window.matchMedia) {
      const mq = window.matchMedia('(prefers-color-scheme: light)');
      const onMq = () => { if (themePref() === 'auto') applyThemePref(); };
      if (mq.addEventListener) mq.addEventListener('change', onMq);
      else if (mq.addListener) mq.addListener(onMq);
    }
  }
} catch {}
applyThemePref();
document.addEventListener('DOMContentLoaded', () => setTimeout(hideBoot, 1500));
function ensureSidebar() {
  if (window.innerWidth < 1000) return;
  const bare = ['/forgot', '/reset', '/welcome'].some((p) => location.pathname.startsWith(p));
  if (bare) return;
  if (document.getElementById('sidebar')) {
    markSidebar();
    return;
  }
  const aside = document.createElement('aside');
  aside.id = 'sidebar';
  aside.innerHTML = `<nav>
    <a href="/" data-side="home"><md-icon>home</md-icon><span>Home</span></a>
    <a href="/wheels" data-side="wheels"><md-icon>movie</md-icon><span>Wheels</span></a>
    <a href="/messages" data-side="messages"><md-icon>chat</md-icon><span>Messages</span></a>
  </nav>`;
  document.body.appendChild(aside);
  document.body.classList.add('has-sidebar');
  markSidebar();
  if (typeof refreshAuth === 'function') refreshAuth();
}
function markSidebar() {
  const path = location.pathname;
  const tab = path === '/' ? 'home'
    : path === '/wheels' ? 'wheels'
    : (path === '/settings' || path === '/admin') ? 'account' : '';
  document.querySelectorAll('#sidebar [data-side]').forEach((a) => {
    a.classList.toggle('active', a.dataset.side === tab);
  });
}
document.addEventListener('DOMContentLoaded', () => { ensureSidebar(); applyBlurPref(); });
function pjaxBar(show) {  let bar = document.getElementById('pjaxbar');
  if (show) {
    if (!bar) {
      bar = document.createElement('div');
      bar.id = 'pjaxbar';
      document.body.appendChild(bar);
    }
    bar.style.display = '';
  } else if (bar) {
    bar.style.display = 'none';
  }
}
async function pjaxGo(url) {
  await pjaxSwap(url, true);
}
document.addEventListener('click', (e) => {
  if (e.defaultPrevented || e.button !== 0) return;
  if (e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
  const t = e.target && e.target.closest ? e.target.closest('a[href],md-text-button[href],md-filled-button[href],md-outlined-button[href],md-filled-tonal-button[href],md-icon-button[href],md-assist-chip[href]') : null;
  if (!t) return;
  if (t.hasAttribute('download') || t.getAttribute('target') === '_blank') return;
  const href = t.getAttribute('href');
  if (!href) return;
  let url;
  try { url = new URL(href, location.href); } catch { return; }
  if (url.protocol !== 'http:' && url.protocol !== 'https:') return;
  if (url.origin !== location.origin) return;
  if (url.pathname.startsWith('/api/')) return;
  e.preventDefault();
  if (url.href === location.href) {
    pjaxSwap(url.href, false);
    return;
  }
  pjaxGo(url.href);
});
window.addEventListener('popstate', async (e) => {
  const url = (e.state && e.state.url) || location.href;
  if (await pjaxSwap(url, false)) {
    window.scrollTo(0, (e.state && e.state.scroll) || 0);
    updateDynamicBlur();
  }
});
function segTabs(el, onPick) {
  if (!el) return null;
  const tabs = [...el.querySelectorAll('md-primary-tab')];
  function pick(tab, silent) {
    if (!tab || tab.style.display === 'none') return;
    tabs.forEach((t) => { t.active = t === tab; });
    if (typeof el.updateFocusableTab === 'function') { try { el.updateFocusableTab(tab); } catch {} }
    if (!silent && onPick) onPick(tab);
  }
  el.addEventListener('change', () => {
    const active = el.activeTab || tabs.find((t) => t.active);
    if (active && onPick) onPick(active);
  });
  tabs.forEach((t) => t.addEventListener('click', () => {
    if (!t.active) pick(t, false);
  }));
  return { pick, btns: tabs };
}
function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[c]));
}
function utcMs(s) {
  const t = String(s).replace(' ', 'T').replace(/Z$/, '') + 'Z';
  const ms = Date.parse(t);
  return isNaN(ms) ? NaN : ms;
}
function fmtAge(s) {
  const t = utcMs(s);
  if (isNaN(t)) return String(s);
  const sec = Math.max(0, Math.floor((Date.now() - t) / 1000));
  if (sec < 60) return sec <= 1 ? '1 second ago' : sec + ' seconds ago';
  const m = Math.floor(sec / 60);
  if (m < 60) return m === 1 ? '1 minute ago' : m + ' minutes ago';
  const h = Math.floor(m / 60);
  if (h < 24) return h === 1 ? '1 hour ago' : h + ' hours ago';
  const d = Math.floor(h / 24);
  if (d < 7) return d === 1 ? '1 day ago' : d + ' days ago';
  if (d < 30) {
    const w = Math.floor(d / 7);
    return w === 1 ? '1 week ago' : w + ' weeks ago';
  }
  const mo = Math.floor(d / 30);
  if (mo < 12) return mo === 1 ? '1 month ago' : mo + ' months ago';
  const y = Math.floor(mo / 12);
  return y === 1 ? '1 year ago' : y + ' years ago';
}
function fmtDate(s) {
  const t = utcMs(s);
  if (isNaN(t)) return String(s);
  return new Date(t).toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' });
}
function fmtAgeDual(s) {
  const t = utcMs(s);
  if (isNaN(t)) return String(s);
  return fmtAge(s) + ' · ' + fmtDate(s);
}
function fmtNum(n) {
  n = Number(n) || 0;
  if (n < 1000) return String(n);
  const units = [[1e9, 'B'], [1e6, 'M'], [1e3, 'K']];
  for (const [v, s] of units) {
    if (n >= v) {
      const x = n / v;
      return (x >= 100 ? String(Math.round(x)) : x.toFixed(1).replace(/\.0$/, '')) + s;
    }
  }
  return String(n);
}
function fmtFull(n) {
  return (Number(n) || 0).toLocaleString('en-US');
}
function submitForgot(e) { if (e) e.preventDefault(); doForgot(); return false; }
async function doForgot() {
  const username = document.getElementById('forgot-username').value.trim();
  const code = document.getElementById('forgot-code').value.trim();
  const password = document.getElementById('forgot-pw').value;
  const password2 = document.getElementById('forgot-pw2');
  const msg = document.getElementById('forgot-msg');
  if (password.length < 6) { msg.textContent = 'Password must be 6+ chars.'; return; }
  if (password2 && password !== password2.value) { msg.textContent = 'Passwords do not match.'; return; }
  const r = await fetch('/api/auth/forgot', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, code, password }),
  });
  const j = await r.json();
  if (!r.ok) { msg.textContent = j.error || 'Failed'; return; }
  msg.innerHTML = 'Password reset! <a class="link" href="/">Sign in</a>';
}
async function doChangePw() {
  const cur = document.getElementById('cp-cur').value;
  const password = document.getElementById('cp-new').value;
  const msg = document.getElementById('cp-msg');
  const r = await fetch('/api/auth/change', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    credentials: 'include', body: JSON.stringify({ current: cur, password }),
  });
  const j = await r.json();
  msg.textContent = r.ok ? 'Password changed.' : (j.error || 'Failed');
}
let BELL = { unread: 0, items: [] };
let DM_BADGE = { unread: 0 };
async function initBell() {
  const slot = document.getElementById('bellSlot');
  if (!slot) { initDmFallback(); return; }
  slot.innerHTML = `
    <span class="bellwrap">
      <md-icon-button id="dmBtnTop" href="/messages" aria-label="Messages"><md-icon id="dmIcon">chat</md-icon></md-icon-button>
      <span id="dmBadge" class="badge" style="display:none"></span>
    </span>
    <span class="bellwrap">
      <md-icon-button id="bellBtn" aria-label="Notifications"><md-icon id="bellIcon">notifications</md-icon></md-icon-button>
      <span id="bellBadge" class="badge" style="display:none"></span>
    </span>
    <md-menu id="bellMenu" anchor="bellBtn" positioning="popover">
      <div id="paneUploads" class="notifpane"></div>
    </md-menu>`;
  document.getElementById('bellBtn').addEventListener('click', async () => {
    await refreshBellData();
    renderBell();
    document.getElementById('bellMenu').show();
  });
  refreshBellBadge();
  refreshDmBadge();
}
function initDmFallback() {
  const bar = document.querySelector('header.topbar');
  if (!bar || document.getElementById('dmBtnTop')) return;
  me().then((u) => {
    if (!u) return;
    const who = document.getElementById('whoami');
    const wrap = document.createElement('span');
    wrap.className = 'bellwrap';
    wrap.innerHTML = `<md-icon-button id="dmBtnTop" href="/messages" aria-label="Messages"><md-icon id="dmIcon">chat</md-icon></md-icon-button><span id="dmBadge" class="badge" style="display:none"></span>`;
    bar.insertBefore(wrap, who || null);
    refreshDmBadge();
  }).catch(() => {});
}
async function refreshDmBadge() {
  const badge = document.getElementById('dmBadge');
  if (!badge) return;
  try {
    const r = await fetch('/api/dm/unread', { credentials: 'include' });
    if (!r.ok) return;
    const j = await r.json();
    const n = Number(j.unread) || 0;
    DM_BADGE.unread = n;
    badge.style.display = n ? '' : 'none';
    badge.textContent = n > 9 ? '9+' : String(n);
    const icon = document.getElementById('dmIcon');
    if (icon) icon.textContent = n ? 'mark_chat_unread' : 'chat';
  } catch { return; }
}
async function refreshBellData() {
  try {
    const r = await fetch('/api/notifications', { credentials: 'include' });
    if (!r.ok) return;
    const j = await r.json();
    BELL.unread = j.unread;
    BELL.items = j.notifications;
  } catch { return; }
}
async function refreshBellBadge() {
  const badge = document.getElementById('bellBadge');
  if (!badge) return;
  await refreshBellData();
  const n = BELL.unread;
  badge.style.display = n ? '' : 'none';
  badge.textContent = n > 9 ? '9+' : String(n);
  document.getElementById('bellIcon').textContent = n ? 'notifications_active' : 'notifications';
}
function renderBell() {
  const badge = document.getElementById('bellBadge');
  const n = BELL.unread;
  badge.style.display = n ? '' : 'none';
  badge.textContent = n > 9 ? '9+' : String(n);
  const pu = document.getElementById('paneUploads');
  pu.innerHTML = BELL.items.length
    ? '<div class="pad"><md-text-button onclick="markAllRead()">Mark all read</md-text-button></div><md-list>' + BELL.items.map((x) =>
      x.kind === 'delete'
        ? `<md-list-item class="${x.read ? '' : 'unread'}" onclick="openNotif(${x.id},0)">`
          + `<div slot="headline">Video removed: ${esc(x.title)}</div>`
          + `<div slot="supporting-text">${esc(x.text)}</div></md-list-item>`
        : `<md-list-item class="${x.read ? '' : 'unread'}" onclick="openNotif(${x.id},${x.video_id})">`
          + `<div slot="headline">${esc(x.username)} uploaded: ${esc(x.title)}</div>`
          + `<div slot="supporting-text">${esc(x.created_at)}</div></md-list-item>`).join('') + '</md-list>'
    : '<p class="muted pad">No notifications yet. Follow channels to get upload alerts.</p>';
}
async function openNotif(id, vid) {
  await fetch('/api/notifications/read', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    credentials: 'include', body: JSON.stringify({ id }),
  });
  if (vid) {
    location.href = '/watch?id=' + vid;
    return;
  }
  await refreshBellData();
  renderBell();
}
async function markAllRead() {
  await fetch('/api/notifications/read', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    credentials: 'include', body: JSON.stringify({}),
  });
  await refreshBellData();
  renderBell();
}
async function adminApprove(id) {
  await fetch('/api/admin/approve', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    credentials: 'include', body: JSON.stringify({ id }),
  });
  await refreshBellData();
  renderBell();
  if (typeof loadAdmin === 'function') loadAdmin();
}
async function adminReject(id) {
  if (!confirm('Reject this account?')) return;
  await fetch('/api/admin/reject', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    credentials: 'include', body: JSON.stringify({ id }),
  });
  await refreshBellData();
  renderBell();
  if (typeof loadAdmin === 'function') loadAdmin();
}
function banMessage(u) {
  if (!u) return null;
  if (u.deleted) {
    let t = 'Your account has been deleted.';
    if (u.deleted_reason) t += '\nReason: ' + u.deleted_reason;
    return t;
  }
  if (u.banned) {
    const r = u.ban_reason ? '\nReason: ' + u.ban_reason : '';
    if (u.ban_days_left != null && u.ban_days_left < 0) return 'You have been banned permanently.' + r;
    let d = Number(u.ban_days_left);
    if (!isFinite(d)) d = 0;
    const ds = d < 1 ? d.toFixed(2) : d.toFixed(1);
    return 'You have been banned for ' + ds + ' days.' + r;
  }
  return null;
}
function checkBanStatus(u) {
  const msg = banMessage(u);
  let ov = document.getElementById('banOverlay');
  if (!msg) {
    if (ov) ov.remove();
    return;
  }
  if (!ov) {
    ov = document.createElement('div');
    ov.id = 'banOverlay';
    ov.innerHTML = `<div class="ban-card">
      <md-icon class="ban-icon">block</md-icon>
      <h2 id="banTitle">Account restricted</h2>
      <p id="banText"></p>
      <md-filled-button id="banClose">Close</md-filled-button>
    </div>`;
    document.body.appendChild(ov);
    document.getElementById('banClose').addEventListener('click', () => {
      ov.style.display = 'none';
    });
    ov.addEventListener('click', (e) => {
      if (e.target === ov) ov.style.display = 'none';
    });
  } else {
    ov.style.display = '';
  }
  const txt = document.getElementById('banText');
  if (txt) txt.innerText = msg;
}
function isBlockedUser(u) {
  return !!(u && (u.deleted || u.banned));
}
document.addEventListener('DOMContentLoaded', () => {
  try {
    if ('scrollRestoration' in history) history.scrollRestoration = 'manual';
    history.replaceState({ url: location.href, scroll: 0 }, '');
  } catch {}
  try {
    sessionStorage.setItem('ws_page_ts', String(Date.now()));
  } catch {}
  refreshAuth();
  initBell();
  setInterval(refreshBellBadge, 60000);
  setInterval(refreshDmBadge, 15000);
});
try {
  if (!window.__wsBfcacheBound) {
    window.__wsBfcacheBound = true;
    window.addEventListener('pageshow', (e) => {
      if (!e || !e.persisted) return;
      let t = 0;
      try {
        t = parseInt(sessionStorage.getItem('ws_page_ts') || '0', 10) || 0;
      } catch {}
      if (Date.now() - t > 2 * 60 * 1000) location.reload();
    });
  }
} catch {}
function vendorComponentsOk() {
  try {
    if (!window.customElements || !customElements.get('md-filled-button') || !customElements.get('md-icon-button')) return false;
  } catch {
    return false;
  }
  return true;
}
function vendorReady() {
  if (!vendorComponentsOk()) return false;
  try {
    if (document.fonts && document.fonts.check && !document.fonts.check('24px "Material Symbols Sharp"')) return false;
  } catch {}
  return true;
}
function vendorClearRetry() {
  try {
    sessionStorage.removeItem('ws_vendor_retry');
  } catch {}
}
function vendorNote() {
  if (document.getElementById('vendorNote')) return;
  const d = document.createElement('div');
  d.id = 'vendorNote';
  d.innerHTML = '<span>Parts of the page failed to load. Check your connection.</span> <md-text-button id="vendorRetry">Reload</md-text-button> <md-text-button id="vendorX" aria-label="Dismiss">Dismiss</md-text-button>';
  document.body.appendChild(d);
  const r = document.getElementById('vendorRetry');
  if (r) r.addEventListener('click', () => location.reload());
  const x = document.getElementById('vendorX');
  if (x) x.addEventListener('click', () => d.remove());
}
function ensureVendor() {
  if (vendorReady()) {
    vendorClearRetry();
    return;
  }
  let n = 0;
  try {
    n = parseInt(sessionStorage.getItem('ws_vendor_retry') || '0', 10) || 0;
  } catch {}
  if (n < 2) {
    try {
      sessionStorage.setItem('ws_vendor_retry', String(n + 1));
    } catch {}
    location.reload();
    return;
  }
  vendorNote();
}
function vendorBoot() {
  if (document.readyState === 'complete') {
    setTimeout(ensureVendor, 2500);
  } else {
    window.addEventListener('load', () => {
      setTimeout(ensureVendor, 2500);
    });
  }
}
try {
  if (!window.__wsVendorBound) {
    window.__wsVendorBound = true;
    vendorBoot();
  }
} catch {}

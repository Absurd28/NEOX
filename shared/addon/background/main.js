/* NEOX background: search choice, Tor private windows, the Linux VPN, routing and the companion hook.
 * NEOX Home and the panel talk to it with runtime messages ({type: ...}). */
"use strict";

const state = {
  search: null,                                   // chosen engine id (null until the user picks)
  tor: { mode: false, state: "off", port: null, error: null },
  vpn: { available: false, proxy: null, held: false, status: null },
  companionAllowed: false,
  shields: null,                                  // Android: the app says whether Shields is on
};
let searchList = null;

const ready = (async () => {
  searchList = await (await fetch(browser.runtime.getURL("search.json"))).json();
  const saved = await browser.storage.local.get(["search", "vpnHold", "companionAllowed"]);
  state.search = saved.search || null;
  state.companionAllowed = !!saved.companionAllowed;
  if (saved.vpnHold) { state.vpn.held = true; }      // dropped before NEOX closed: keep blocking
  NeoxPlatform.onAppState(onAppState);
  if (NeoxPlatform.kind === "desktop") { connectVpnHost(); shieldsInPrivate(); }
})();

// Shields (uBlock Origin) also in private windows; it may be installed just after NEOX starts
const SHIELDS_ID = "uBlock0@raymondhill.net";
function shieldsInPrivate() {
  browser.neox.shieldsInPrivate().catch((e) => console.warn("NEOX Shields in private windows:", e && e.message));
}
if (browser.management && browser.management.onInstalled) {
  browser.management.onInstalled.addListener((info) => {
    if (info.id === SHIELDS_ID && NeoxPlatform.kind === "desktop") shieldsInPrivate();
  });
}

function publicState() {
  return {
    platform: NeoxPlatform.kind,
    search: state.search,
    engines: searchList ? searchList.engines : [],
    defaultEngine: searchList ? searchList.default : null,
    tor: { ...state.tor },
    vpn: { available: state.vpn.available, on: !!state.vpn.proxy, held: state.vpn.held, status: state.vpn.status },
    companionAllowed: state.companionAllowed,
    shields: state.shields,
    version: browser.runtime.getManifest().version,
  };
}

const pages = new Set();                           // open NEOX Home / panel ports
function broadcast() { const s = publicState(); for (const p of pages) { try { p.postMessage({ type: "state", state: s }); } catch (_) {} } }

// ---------------------------------------------------------------- routing
browser.proxy.onRequest.addListener((details) => NeoxRoute.decide(details, state), { urls: ["<all_urls>"] });
browser.proxy.onError.addListener((e) => console.warn("NEOX routing:", e && e.message));
// WebRTC goes only through the proxy (Tor or the VPN), so a call can't reveal the real address.
// The desktop sets the same in its prefs; on Android the add-on sets it (permission "privacy").
if (browser.privacy && browser.privacy.network && browser.privacy.network.webRTCIPHandlingPolicy) {
  browser.privacy.network.webRTCIPHandlingPolicy.set({ value: "disable_non_proxied_udp" }).catch(() => {});
}

// ---------------------------------------------------------------- search
async function setSearch(id) {
  await ready;
  const engine = NeoxSearch.engineById(searchList, id);
  await NeoxPlatform.setDefaultSearch(engine);
  state.search = engine.id;
  await browser.storage.local.set({ search: engine.id });
  broadcast();
  return engine.id;
}

// ---------------------------------------------------------------- Tor private windows
// While Tor mode is on, every private window goes through Tor (private windows share one session,
// so mixing Tor and non-Tor private windows would let sites link them).
async function torWindow() {
  state.tor.mode = true;
  state.tor.error = null;
  const win = await browser.windows.create({ incognito: true, url: browser.runtime.getURL("home/home.html") + "#tor" });
  if (state.tor.state !== "on") {
    state.tor.state = "starting";
    broadcast();
    try {
      const r = await NeoxPlatform.torStart();
      if (r && r.state === "on") Object.assign(state.tor, { state: "on", port: r.port });
    } catch (e) {
      Object.assign(state.tor, { state: "error", error: String(e && e.message || e) });
    }
  }
  broadcast();
  return win.id;
}

async function torOff() {
  state.tor.mode = false;
  try { await NeoxPlatform.torStop(); } catch (_) {}
  Object.assign(state.tor, { state: "off", port: null, error: null });
  broadcast();
}

// desktop: the last private window closed, so Tor mode ends and NEOX's Tor stops
// (on Android the app opens and closes Tor tabs itself and has no windows or shortcuts here)
if (browser.windows && browser.windows.onRemoved) {
  browser.windows.onRemoved.addListener(async () => {
    if (!state.tor.mode) return;
    const wins = await browser.windows.getAll();
    if (!wins.some((w) => w.incognito)) await torOff();
  });
}
if (browser.commands && browser.commands.onCommand) {
  browser.commands.onCommand.addListener((name) => { if (name === "new-tor-window") torWindow(); });
}

// the app (Android) reports Tor and VPN state
function onAppState(m) {
  if (typeof m.shields === "boolean") state.shields = m.shields;
  if (m.tor) {
    // Android: private tabs go through Tor while the app's Tor mode is on
    state.tor.mode = !!m.tor.mode;
  }
  if (m.tor) Object.assign(state.tor, { state: m.tor.state, port: m.tor.port || null, error: m.tor.error || null });
  if (m.vpn) {
    state.vpn.available = true;
    state.vpn.proxy = m.vpn.proxy || null;          // "only NEOX": the app's local SOCKS port
    state.vpn.held = !!m.vpn.held;
    state.vpn.status = m.vpn;
  }
  if (m.search && searchList && searchList.engines.some((e) => e.id === m.search)) state.search = m.search;
  NeoxPlatform.applied(state);
  broadcast();
}

// ---------------------------------------------------------------- NEOX VPN on Linux (neox-vpnd)
// The native host org.neox.vpn relays to the root service. In "only NEOX" mode NEOX sends its pages
// through the tunnel's SOCKS proxy; if the tunnel drops, it keeps holding pages back until the user
// turns the VPN off.
let vpnPort = null, vpnSeq = 0;
const vpnWaiters = new Map();

function connectVpnHost() {
  let port;
  try { port = browser.runtime.connectNative("org.neox.vpn"); } catch (_) { return; }
  port.onMessage.addListener((m) => {
    if (m && m.type === "vpn_result") {
      const w = vpnWaiters.get(m.id); vpnWaiters.delete(m.id); if (w) w(m);
    }
  });
  port.onDisconnect.addListener(() => {
    vpnPort = null;
    state.vpn.available = false;
    for (const w of vpnWaiters.values()) w({ ok: false, error: "NEOX VPN's helper stopped." });
    vpnWaiters.clear();
    broadcast();
  });
  vpnPort = port;
  vpnCall("status").then((r) => { if (r.ok !== false || "connected" in r) { state.vpn.available = true; applyVpn(r); } });
}

function vpnCall(method, params = {}) {
  return new Promise((resolve) => {
    if (!vpnPort) return resolve({ ok: false, error: "NEOX VPN is not installed on this computer.", service: false });
    const id = "v" + (++vpnSeq);
    vpnWaiters.set(id, resolve);
    vpnPort.postMessage({ type: "vpn", id, method, params });
    setTimeout(() => { if (vpnWaiters.has(id)) { vpnWaiters.delete(id); resolve({ ok: false, error: "NEOX VPN did not answer." }); } }, 120000);
  });
}

async function applyVpn(st) {
  const { vpnHold } = await browser.storage.local.get("vpnHold");
  const c = st && st.ok !== false ? st.connection : null;
  if (c && c.scope === "neox") {
    const p = c.proxy || vpnHold || null;
    if (p) await browser.storage.local.set({ vpnHold: p });
    state.vpn.proxy = p; state.vpn.held = false;
  } else if (c) {                                   // whole computer: NEOX needs no proxy
    await browser.storage.local.remove("vpnHold");
    state.vpn.proxy = null; state.vpn.held = false;
  } else {
    state.vpn.proxy = null; state.vpn.held = !!vpnHold;
  }
  state.vpn.status = st;
  broadcast();
}

async function vpnRequest(method, params) {
  if (method === "release") {                      // "turn the VPN off" while it is down
    await browser.storage.local.remove("vpnHold");
    await vpnCall("disconnect");
    await applyVpn(await vpnCall("status"));
    return { ok: true };
  }
  const r = await vpnCall(method, params);
  if (method === "disconnect" && r.ok) await browser.storage.local.remove("vpnHold");
  if ("connected" in r || r.service === false) await applyVpn(r);
  return { ...r, held: state.vpn.held };
}
setInterval(() => { if (vpnPort) vpnCall("status").then(applyVpn); }, 10000);

// ---------------------------------------------------------------- pages and companions
browser.runtime.onConnect.addListener((p) => {
  if (p.name !== "neox-page") return;
  pages.add(p);
  p.onDisconnect.addListener(() => pages.delete(p));
  ready.then(() => p.postMessage({ type: "state", state: publicState() }));
});

browser.runtime.onMessage.addListener(async (m) => {
  await ready;
  switch (m && m.type) {
    case "state": return publicState();
    case "setSearch": return { search: await setSearch(m.id) };
    case "resolve": return { url: NeoxSearch.resolve(searchList, state.search || searchList.default, m.text) };
    case "torWindow": return { windowId: await torWindow() };
    case "torOff": await torOff(); return { ok: true };
    case "vpn": return vpnRequest(m.method, m.params || {});
    case "allowCompanion":
      state.companionAllowed = !!m.allowed;
      await browser.storage.local.set({ companionAllowed: state.companionAllowed });
      broadcast();
      return { ok: true };
    default: return { ok: false, error: "unknown message" };
  }
});

// ---------------------------------------------------------------- companion commands
// An allowed companion (lib/companion.js checks every message first) may open, search, read, click
// and go back, on desktop. Commands run one at a time in the active tab of the user's last normal
// window, never in a private window, so Tor browsing stays out of a companion's reach. Every command
// that changes the page answers with the page's new state, so the companion can check it.
const COMPANION_COMMANDS = NeoxPlatform.kind === "desktop" ? NeoxCompanion.COMMANDS : [];
const READ_MAX = 20000;                            // characters of page text a "read" returns
let companionQueue = Promise.resolve();
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function companionTab() {
  let win = null;
  try {
    const w = await browser.windows.getLastFocused({ windowTypes: ["normal"] });
    if (w && !w.incognito) win = w;
  } catch (_) {}
  if (!win) win = (await browser.windows.getAll({ windowTypes: ["normal"] })).find((w) => !w.incognito) || null;
  if (!win) {
    const w = await browser.windows.create({ incognito: false });
    return w.tabs[0];
  }
  const [tab] = await browser.tabs.query({ active: true, windowId: win.id });
  return tab;
}

function waitLoaded(tabId, timeoutMs = 30000) {
  return new Promise((resolve) => {
    const done = () => { browser.tabs.onUpdated.removeListener(listener); clearTimeout(timer); resolve(); };
    const listener = (id, info) => { if (id === tabId && info.status === "complete") done(); };
    const timer = setTimeout(done, timeoutMs);
    browser.tabs.onUpdated.addListener(listener);
    browser.tabs.get(tabId).then((t) => { if (t.status === "complete") done(); }).catch(done);
  });
}

async function pageNow(tabId) {
  const t = await browser.tabs.get(tabId);
  return { url: t.url, title: t.title, loading: t.status === "loading" };
}

// runs inside the page (as a content script): what it shows now
function readInPage(max) {
  const norm = (s) => String(s || "").replace(/\s+/g, " ").trim();
  const all = norm(document.body ? document.body.innerText : "");
  const links = [...document.querySelectorAll("a[href]")]        // a.href is the resolved address
    .map((a) => ({ text: norm(a.innerText).slice(0, 120), href: a.href }))
    .filter((l) => l.text && /^https?:/.test(l.href)).slice(0, 20);
  return { text: all.slice(0, max), truncated: all.length > max, links };
}

// runs inside the page: click the one visible link or button labelled `want` (an exact label first,
// then one that contains it); none or several is an error, never a guess
function clickInPage(want) {
  const norm = (s) => String(s || "").replace(/\s+/g, " ").trim().toLowerCase();
  const w = norm(want);
  const els = [...document.querySelectorAll("a[href], button, [role=button], [role=link], input[type=submit], input[type=button], summary")]
    .filter((e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && !e.disabled; });
  const label = (e) => norm(e.innerText || e.value || e.getAttribute("aria-label") || e.title);
  let hits = els.filter((e) => label(e) === w);
  if (!hits.length) hits = els.filter((e) => label(e).includes(w));
  // the same link shown twice (same address) is one choice
  const seen = new Set();
  hits = hits.filter((e) => { const k = e.href ? "href:" + e.href : e; if (seen.has(k)) return false; seen.add(k); return true; });
  if (hits.length !== 1) return { found: hits.length, candidates: hits.slice(0, 5).map((e) => label(e).slice(0, 80)) };
  const text = label(hits[0]).slice(0, 120);
  hits[0].click();
  return { found: 1, text };
}

const inPage = async (tabId, fn, arg) =>
  (await browser.tabs.executeScript(tabId, { code: `(${fn})(${JSON.stringify(arg)})` }))[0];

async function companionRun(c) {
  const tab = await companionTab();
  if (c.type === "open" || c.type === "search") {
    let url = c.url, engine = null;
    if (c.type === "search") {
      engine = NeoxSearch.engineById(searchList, state.search || searchList.default);
      url = NeoxSearch.searchUrl(engine, c.query);
    }
    await browser.windows.update(tab.windowId, { focused: true });
    await browser.tabs.update(tab.id, { url, active: true });
    await sleep(300);
    await waitLoaded(tab.id);
    return { ok: true, ...(await pageNow(tab.id)), ...(engine ? { engine: engine.name } : {}) };
  }
  if (c.type === "read") {
    const now = await pageNow(tab.id);
    if (!/^(https?|file):/.test(now.url || "")) return { ok: true, ...now, text: "", links: [], note: "a NEOX page with no readable text" };
    return { ok: true, ...now, ...(await inPage(tab.id, readInPage, READ_MAX)) };
  }
  if (c.type === "click") {
    if (!/^(https?|file):/.test(tab.url || "")) return { ok: false, error: "not-found", detail: "this NEOX page has nothing a companion may click" };
    const r = await inPage(tab.id, clickInPage, c.target);
    if (r.found === 0) return { ok: false, error: "not-found", detail: `no link or button labelled "${c.target}" on this page` };
    if (r.found > 1) return { ok: false, error: "ambiguous", detail: `${r.found} links or buttons match "${c.target}"`, candidates: r.candidates };
    await sleep(500);
    await waitLoaded(tab.id);
    return { ok: true, clicked: r.text, ...(await pageNow(tab.id)) };
  }
  if (c.type === "back") {
    const before = tab.url;
    try { await browser.tabs.goBack(tab.id); } catch (_) {}
    for (let i = 0; i < 20 && (await browser.tabs.get(tab.id)).url === before; i++) await sleep(250);
    if ((await browser.tabs.get(tab.id)).url === before) return { ok: false, error: "failed", detail: "there is no earlier page in this tab" };
    await waitLoaded(tab.id);
    return { ok: true, ...(await pageNow(tab.id)) };
  }
  return { ok: false, error: "unknown-command" };
}

function companionCommand(c) {
  const result = companionQueue.then(() => companionRun(c))
    .catch((e) => ({ ok: false, error: "failed", detail: String((e && e.message) || e).slice(0, 300) }));
  companionQueue = result;
  return result;
}

browser.runtime.onMessageExternal.addListener((m, sender) => {
  if (!NeoxCompanion.COMPANION_IDS.includes(sender.id)) return undefined;   // anyone else: no answer
  return ready.then(() => {
    const r = NeoxCompanion.handle(m, sender.id, state.companionAllowed, browser.runtime.getManifest().version,
      COMPANION_COMMANDS);
    return r.run ? companionCommand(r.run) : r;
  });
});

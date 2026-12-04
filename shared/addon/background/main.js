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

browser.runtime.onMessageExternal.addListener((m, sender) =>
  Promise.resolve(NeoxCompanion.handle(m, sender.id, state.companionAllowed, browser.runtime.getManifest().version)));

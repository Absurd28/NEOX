"use strict";
const $ = (id) => document.getElementById(id);
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
const UBO = "uBlock0@raymondhill.net";
let st = null;

function tick() {
  const d = new Date();
  $("time").textContent = d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  const h = d.getHours();
  $("hello").textContent = (h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening") + " · " +
    d.toLocaleDateString([], { weekday: "long", day: "numeric", month: "long" });
}
tick(); setInterval(tick, 10000);

function engineName() {
  if (!st) return "…";
  const e = st.engines.find((x) => x.id === (st.search || st.defaultEngine));
  return e ? e.name : "…";
}

function render(s) {
  st = s;
  $("engine").textContent = engineName();
  $("q").placeholder = `Search with ${engineName()} or type an address`;
  if (!s.search && !sessionStorage.getItem("chooserSkipped")) showChooser();

  // the Tor banner, in private windows while Tor mode is on
  const torWin = browser.extension.inIncognitoContext && s.tor.mode;
  $("tor").hidden = !torWin;
  if (torWin) {
    const t = s.tor;
    $("tor").className = "tor " + (t.state === "on" ? "on" : t.state === "error" ? "bad" : "busy");
    $("tor-title").textContent = t.state === "on" ? "Private window with Tor" : t.state === "error" ? "Tor could not connect" : "Connecting to Tor…";
    $("tor-sub").textContent = t.state === "on"
      ? "Pages in private windows go through the Tor network. Nothing is kept when you close them."
      : t.state === "error" ? (t.error || "Check your internet connection and try again.")
        : "Pages wait until Tor is ready, so nothing goes out without it.";
  }

  if (s.vpn.available) {
    const chip = $("chip-vpn");
    chip.hidden = false;
    const c = s.vpn.status && s.vpn.status.connection;
    chip.className = s.vpn.held ? "bad" : c ? "on" : "";
    chip.textContent = s.vpn.held ? "⛔ VPN dropped · pages held back"
      : c ? `🔐 VPN on · ${c.city || c.country || "any country"} · ${c.scope === "neox" ? "only NEOX" : "whole computer"}` : "🔐 VPN off";
  }
}

function showChooser() {
  $("engines").innerHTML = st.engines.map((e) =>
    `<button data-id="${esc(e.id)}"><b>${esc(e.name)}</b><small>${esc(e.about)}</small></button>`).join("");
  $("chooser").hidden = false;
}
$("engines").addEventListener("click", async (ev) => {
  const b = ev.target.closest("button[data-id]");
  if (!b) return;
  await browser.runtime.sendMessage({ type: "setSearch", id: b.dataset.id });
  $("chooser").hidden = true;
  $("q").focus();
});
$("skip").addEventListener("click", () => { sessionStorage.setItem("chooserSkipped", "1"); $("chooser").hidden = true; });
$("engine").addEventListener("click", () => { if (st) showChooser(); });

$("search").addEventListener("submit", async (ev) => {
  ev.preventDefault();
  const text = $("q").value.trim();
  if (!text) return;
  const { url } = await browser.runtime.sendMessage({ type: "resolve", text });
  location.href = url;
});

// top sites (not in private windows: they would show the normal window's history)
if (!browser.extension.inIncognitoContext) {
  browser.topSites.get({ limit: 8 }).then((sites) => {
    $("sites").innerHTML = sites.map((s) => {
      let host = "";
      try { host = new URL(s.url).host.replace(/^www\./, ""); } catch (_) { return ""; }
      return `<a href="${esc(s.url)}" title="${esc(s.title || host)}"><span class="ico">${esc((host[0] || "•").toUpperCase())}</span><span>${esc(host)}</span></a>`;
    }).join("");
  }).catch(() => {});
}

// Shields is uBlock Origin: say "on" only if it really is installed and enabled
(browser.management ? browser.management.get(UBO) : Promise.reject(new Error("no management API")))
  .then((a) => { $("chip-shields").textContent = a.enabled ? "🛡️ Shields: ads and trackers blocked" : "🛡️ Shields off"; $("chip-shields").className = a.enabled ? "on" : "bad"; })
  .catch(() => { $("chip-shields").textContent = "🛡️ Shields not installed"; $("chip-shields").className = "bad"; });

const port = browser.runtime.connect({ name: "neox-page" });
port.onMessage.addListener((m) => { if (m.type === "state") render(m.state); });

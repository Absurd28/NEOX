#!/usr/bin/env python3
"""NEOX desktop smoke test: start an installed NEOX through geckodriver (WebDriver) and check what
a person would get. Python standard library only, so it runs the same on Linux, Windows and macOS.

    smoke.py --app <NEOX binary> --geckodriver <geckodriver> [--version 0.1.1] [--headless]
             [--expect-vpn] [--expect-tor] [--offline]

Checks (each one prints PASS or FAIL with what it saw):
  app        the app calls itself NEOX (name, vendor, brand strings, window title), never Firefox
  version    neox.version is the expected NEOX version; Gecko is the pinned ESR
  prefs      NEOX's privacy defaults are the app's defaults
  search     exactly NEOX's five engines, Startpage by default, no other engine
  addons     NEOX's add-on is built in and allowed in private windows; Shields (uBlock Origin) is
             installed, active and also allowed in private windows
  home       new tabs and the home page are NEOX Home; on first run it offers the search chooser
  gpc        Sec-GPC: 1 is sent and navigator.globalPrivacyControl is true
  canvas     fingerprinting protection adds per-site noise to what a canvas reads back
  companion  a stand-in companion (AIRA's id) is refused until allowed; then hello lists the five
             commands, open/read/click/back work in one tab with the page's state in each answer,
             unclear clicks and non-web addresses are refused, and a private window is never used
             (online: search uses the chosen engine)
  shields    with Gecko's own tracking protection off, Shields alone blocks tracker scripts while a
             library from a CDN still loads (needs the internet)
  https      HTTPS-only turns http://example.com into https:// (needs the internet)
  vpn        (--expect-vpn) the VPN panel reaches neox-vpnd through the org.neox.vpn helper
  tor        (--expect-tor) a private window with Tor reaches the Tor network (needs the internet)
"""
from __future__ import annotations

import argparse
import http.server
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request

ENGINES = ["Startpage", "Brave Search", "Mojeek", "Qwant", "Ecosia"]
NEOX_ID = "neox@neox.browser"
SHIELDS_ID = "uBlock0@raymondhill.net"
TRACKERS = ["https://connect.facebook.net/en_US/fbevents.js", "https://www.googletagmanager.com/gtag/js?id=G-TEST"]
CDN = "https://cdnjs.cloudflare.com/ajax/libs/jquery/3.7.1/jquery.min.js"

results: list[tuple[str, bool, str]] = []


def check(name: str, ok: bool, detail: str = "") -> bool:
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}  {name:8} {detail}", flush=True)
    return ok


# ------------------------------------------------------------------ a page server on this computer
COMPANION_PAGES = {
    "/companion": "<title>Companion test</title><p>NEOX companion page</p><a href=/companion2>Next page</a>"
                  "<p><a href=/x1>Twice</a> <a href=/x2>Twice</a></p>",
    "/companion2": "<title>Companion two</title><p>The second page</p>",
    "/private": "<title>Private page</title><p>Only in a private window</p>",
}


class Pages(http.server.BaseHTTPRequestHandler):
    seen: dict[str, dict] = {}
    reports: list = []                    # what the test companion posts back (check_companion)

    def do_POST(self):  # noqa: N802
        n = int(self.headers.get("Content-Length") or 0)
        Pages.reports.append(json.loads(self.rfile.read(n) or b"null"))
        self.send_response(204)
        self.end_headers()

    def do_GET(self):  # noqa: N802 (http.server's name)
        path = self.path.split("?")[0]
        Pages.seen[path] = {k.lower(): v for k, v in self.headers.items()}
        body = b"<!doctype html><meta charset=utf-8><title>NEOX smoke</title><p id=hello>hello</p>"
        if path in COMPANION_PAGES:
            body = ("<!doctype html><meta charset=utf-8>" + COMPANION_PAGES[path]).encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


def serve() -> tuple[http.server.ThreadingHTTPServer, str]:
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Pages)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, f"http://127.0.0.1:{srv.server_address[1]}"


# ------------------------------------------------------------------ a small WebDriver client
class WebDriverError(Exception):
    pass


class Driver:
    def __init__(self, url: str):
        self.url, self.sid = url, None
        self.script_ms = 30_000  # WebDriver's default script timeout

    def call(self, method: str, path: str, body: dict | None = None, timeout: float = 120):
        data = json.dumps(body if body is not None else {}).encode() if method == "POST" else None
        req = urllib.request.Request(self.url + path, data=data, method=method,
                                     headers={"Content-Type": "application/json; charset=utf-8"})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return json.loads(r.read())["value"]
        except urllib.error.HTTPError as e:
            v = json.loads(e.read() or b"{}").get("value", {})
            raise WebDriverError(f"{v.get('error')}: {v.get('message')}") from None

    def s(self, method: str, path: str, body: dict | None = None, timeout: float = 120):
        return self.call(method, f"/session/{self.sid}{path}", body, timeout)

    def start(self, caps: dict) -> dict:
        v = self.call("POST", "/session", {"capabilities": {"alwaysMatch": caps}}, timeout=180)
        self.sid = v["sessionId"]
        return v["capabilities"]

    def context(self, ctx: str) -> None:
        self.s("POST", "/moz/context", {"context": ctx})

    def run(self, script: str, *args, timeout: float = 120):
        """Run script (its body may await; its return value comes back) for up to timeout seconds."""
        # the session's own script timeout would otherwise end a longer wait first, such as Tor's
        # first connection to the network
        ms = int(timeout * 1000)
        if ms != self.script_ms:
            self.s("POST", "/timeouts", {"script": ms})
            self.script_ms = ms
        return self.s("POST", "/execute/sync", {"script": f"return (async () => {{ {script} }})();",
                                                "args": list(args)}, timeout + 30)

    def go(self, url: str) -> None:
        self.s("POST", "/url", {"url": url})

    def where(self) -> str:
        return self.s("GET", "/url")

    def quit(self) -> None:
        if self.sid:
            try:
                self.call("DELETE", f"/session/{self.sid}", timeout=30)
            except (OSError, WebDriverError):
                pass


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def wait_for(fn, seconds: float, step: float = 1.0):
    """Call fn until it returns something true, or the time is up (then return its last value)."""
    end = time.time() + seconds
    while True:
        v = fn()
        if v or time.time() > end:
            return v
        time.sleep(step)


# ------------------------------------------------------------------ checks
BRAND_FTL = "resource:///localization/en-US/branding/brand.ftl"
BRANDINGS_FTL = "resource://gre/localization/en-US/toolkit/branding/brandings.ftl"
FEATURES = ["-firefoxview-brand-name", "-firefox-home-brand-name", "-screenshots-brand-name",
            "-translations-brand-name", "-firefox-suggest-brand-name", "-firefoxlabs-brand-name"]


def ftl_terms(text: str) -> dict[str, str]:
    out = {}
    for line in text.splitlines():
        m = re.match(r"^(-[\w-]+)\s*=\s*(.*)$", line)
        if m:
            out[m.group(1)] = m.group(2).strip()
    return out


def check_app(d: Driver, args) -> None:
    d.context("chrome")
    info = d.run("""
        const bundle = Services.strings.createBundle("chrome://branding/locale/brand.properties");
        const prop = (k) => { try { return bundle.GetStringFromName(k); } catch (e) { return null; } };
        const text = async (u) => { try { return await (await fetch(u)).text(); } catch (e) { return "ERROR " + e; } };
        const win = Services.wm.getMostRecentWindow("navigator:browser");
        return {name: Services.appinfo.name, vendor: Services.appinfo.vendor,
                short: prop("brandShortName"), full: prop("brandFullName"),
                brand: await text(arguments[0]), brandings: await text(arguments[1]),
                title: win ? win.document.title : "", gecko: Services.appinfo.platformVersion,
                neox: Services.prefs.getDefaultBranch("").getStringPref("neox.version", "")};""",
                 BRAND_FTL, BRANDINGS_FTL)
    terms = ftl_terms(info["brand"])
    features = ftl_terms(info["brandings"])
    names = {"app": info["name"], "vendor": info["vendor"], "short": info["short"], "full": info["full"],
             "brand.ftl short": terms.get("-brand-short-name"),
             "brand.ftl full": terms.get("-brand-full-name"), "brand.ftl vendor": terms.get("-vendor-short-name")}
    wrong = {k: v for k, v in names.items() if v != "NEOX"}
    stray = [f"{k} = {v}" for k, v in terms.items() if re.search(r"firefox|mozilla", v, re.I)]
    stray += [f"{k} = {features.get(k)}" for k in FEATURES if not (features.get(k) or "").startswith("NEOX")]
    title_ok = "NEOX" in info["title"] and not re.search(r"firefox|mozilla", info["title"], re.I)
    check("app", not wrong and not stray and title_ok,
          f"window {info['title']!r}" + (f"; not NEOX: {wrong}" if wrong else "") +
          (f"; still Firefox/Mozilla: {stray[:6]}" if stray else ""))
    want = args.version
    check("version", info["neox"] == want and info["gecko"].startswith(args.gecko),
          f"NEOX {info['neox']!r} (want {want!r}), Gecko {info['gecko']}")


def check_prefs(d: Driver) -> None:
    d.context("chrome")
    got = d.run("""
        const b = Services.prefs.getDefaultBranch("");
        const v = (n) => { try { const t = b.getPrefType(n);
          return t === b.PREF_BOOL ? b.getBoolPref(n) : t === b.PREF_INT ? b.getIntPref(n) :
                 t === b.PREF_STRING ? b.getStringPref(n) : null; } catch (e) { return null; } };
        return Object.fromEntries(arguments[0].map((n) => [n, v(n)]));""",
                ["dom.security.https_only_mode", "network.cookie.cookieBehavior", "browser.contentblocking.category",
                 "privacy.fingerprintingProtection", "privacy.globalprivacycontrol.enabled",
                 "toolkit.telemetry.enabled", "datareporting.healthreport.uploadEnabled", "app.normandy.enabled",
                 "network.proxy.failover_direct", "identity.fxaccounts.enabled", "browser.search.suggest.enabled"])
    want = {"dom.security.https_only_mode": True, "network.cookie.cookieBehavior": 5,
            "browser.contentblocking.category": "strict", "privacy.fingerprintingProtection": True,
            "privacy.globalprivacycontrol.enabled": True, "toolkit.telemetry.enabled": False,
            "datareporting.healthreport.uploadEnabled": False, "app.normandy.enabled": False,
            "network.proxy.failover_direct": False, "identity.fxaccounts.enabled": False,
            "browser.search.suggest.enabled": False}
    bad = {k: got.get(k) for k, v in want.items() if got.get(k) != v}
    check("prefs", not bad, "all as NEOX sets them" if not bad else f"differs: {bad}")


def check_search(d: Driver) -> None:
    d.context("chrome")
    s = d.run("""
        const {SearchService} = ChromeUtils.importESModule("moz-src:///toolkit/components/search/SearchService.sys.mjs");
        await SearchService.init();
        const visible = (await SearchService.getVisibleEngines()).map((e) => e.name);
        const all = (await SearchService.getEngines()).map((e) => e.name);
        return {visible, all, def: (await SearchService.getDefault()).name,
                priv: (await SearchService.getDefaultPrivate()).name};""")
    other = [n for n in s["all"] if n not in ENGINES]
    ok = sorted(s["visible"]) == sorted(ENGINES) and s["def"] == "Startpage" and not other
    check("search", ok, f"engines {s['visible']}, default {s['def']}, private {s['priv']}, others {other}")


def check_addons(d: Driver) -> None:
    d.context("chrome")

    def state():
        return d.run("""
            const {AddonManager} = ChromeUtils.importESModule("resource://gre/modules/AddonManager.sys.mjs");
            const out = {};
            for (const id of arguments[0]) {
              const a = await AddonManager.getAddonByID(id);
              const p = WebExtensionPolicy.getByID(id);
              out[id] = a ? {active: a.isActive, hidden: a.hidden, builtin: a.isBuiltin, version: a.version,
                             privateOK: !!(p && p.privateBrowsingAllowed)} : null;
            }
            return out;""", [NEOX_ID, SHIELDS_ID])

    def ready():
        st = state()
        n, u = st[NEOX_ID], st[SHIELDS_ID]
        return st if (n and n["active"] and n["privateOK"] and u and u["active"] and u["privateOK"]) else None

    st = wait_for(ready, 60, 2) or state()
    n, u = st[NEOX_ID], st[SHIELDS_ID]
    ok = bool(n and n["active"] and n["builtin"] and n["privateOK"] and u and u["active"] and u["privateOK"])
    check("addons", ok, f"NEOX {n}, Shields {u}")


def ext_page(d: Driver, path: str) -> str:
    """The URL of a NEOX add-on page; leaves the driver in content context, ready to open it."""
    d.context("chrome")
    url = d.run("return WebExtensionPolicy.getByID(arguments[0]).getURL(arguments[1]);", NEOX_ID, path)
    d.context("content")
    return url


def page_message(d: Driver, msg: dict, timeout: float = 120):
    """Send a runtime message from a NEOX page (content context) to NEOX's background."""
    d.context("content")
    raw = d.run("""
        const w = window.wrappedJSObject || window;  // Marionette may run on the page's own window
        const r = await w.browser.runtime.sendMessage(w.JSON.parse(arguments[0]));
        return w.JSON.stringify(r);""", json.dumps(msg), timeout=timeout)
    return json.loads(raw)


# a stand-in companion with AIRA's id, installed for this test only (temporary add-ons may be unsigned)
COMPANION_ID = "aira@airux.os"
COMPANION_FILES = {
    "manifest.json": json.dumps({
        "manifest_version": 2, "name": "Companion test", "version": "1.0",
        "browser_specific_settings": {"gecko": {"id": COMPANION_ID}},
        "permissions": ["http://127.0.0.1/*"], "background": {"scripts": ["bg.js"]}}),
    "t.html": "<!doctype html><meta charset=utf-8><title>Companion test</title>",
    # "send": one message to NEOX, answered at once; "go": several in a row in the background (they
    # move the very tab this page is in), then the answers are posted to the test's own server
    "bg.js": """
browser.runtime.onMessage.addListener((m) => {
  if (m.type === "send") return browser.runtime.sendMessage("neox@neox.browser", m.msg);
  if (m.type === "go") {
    (async () => {
      const out = [];
      for (const s of m.steps) {
        try { out.push(await browser.runtime.sendMessage("neox@neox.browser", s)); }
        catch (e) { out.push({ thrown: String(e) }); }
      }
      await fetch(m.report, { method: "POST", body: JSON.stringify(out) });
    })();
    return Promise.resolve({ started: true });
  }
});""",
}


def companion_xpi() -> str:
    import base64
    import io
    import zipfile
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        for name, text in COMPANION_FILES.items():
            z.writestr(name, text)
    return base64.b64encode(buf.getvalue()).decode()


def check_companion(d: Driver, base: str, args) -> None:
    """An allowed companion runs NEOX's five commands in normal windows, and nothing else."""
    d.s("POST", "/moz/addon/install", {"addon": companion_xpi(), "temporary": True})
    d.context("chrome")
    page = wait_for(lambda: d.run("const p = WebExtensionPolicy.getByID(arguments[0]); return p ? p.getURL('t.html') : null;",
                                  COMPANION_ID), 20)

    def send(msg):
        d.context("content")
        if d.where() != page:
            d.go(page)
        return page_message(d, {"type": "send", "msg": msg})

    bad = []
    r = send({"type": "hello"})
    if r.get("error") != "companion-not-allowed":
        bad.append(f"hello before allowing: {r}")
    d.go(ext_page(d, "panel/panel.html"))
    page_message(d, {"type": "allowCompanion", "allowed": True})
    r = send({"type": "hello"})
    if not (r.get("ok") and r.get("commands") == ["open", "search", "read", "click", "back"] and r.get("neox") == args.version):
        bad.append(f"hello: {r}")
    for url in ["file:///etc/passwd", "about:config", "javascript:alert(1)"]:
        r = send({"type": "open", "url": url})
        if r.get("error") != "bad-argument":
            bad.append(f"open {url}: {r}")

    # a private window is never used, even when it was focused last
    d.context("chrome")
    d.run("""const w = OpenBrowserWindow({private: true});
             await new Promise((r) => w.addEventListener("load", r, {once: true}));
             w.gBrowser.selectedBrowser.loadURI(Services.io.newURI(arguments[0]),
               {triggeringPrincipal: Services.scriptSecurityManager.getSystemPrincipal()});
             w.focus();""", base + "/private")
    time.sleep(2)
    r = send({"type": "read"})
    if not r.get("ok") or "/private" in str(r.get("url")):
        bad.append(f"read with a private window open: {r}")
    d.context("chrome")
    d.run("""for (const w of Services.wm.getEnumerator("navigator:browser"))
               if (PrivateBrowsingUtils.isWindowPrivate(w)) w.close();""")

    # open, read, click, back in one tab, then the two click errors (and a search when online)
    steps = [{"type": "open", "url": base + "/companion"}, {"type": "read"}, {"type": "click", "target": "Next page"},
             {"type": "back"}, {"type": "click", "target": "Twice"}, {"type": "click", "target": "Nowhere"}]
    if not args.offline:
        steps.append({"type": "search", "query": "NEOX browser"})
    Pages.reports.clear()
    d.context("content")
    d.go(page)
    page_message(d, {"type": "go", "steps": steps, "report": base + "/report"})
    if not wait_for(lambda: Pages.reports, 150, 1):
        bad.append("the companion's commands did not finish within 150 s")
    else:
        o, rd, cl, bk, amb, nf, *rest = Pages.reports[0] + [None] * 7
        if not (o and o.get("ok") and o.get("url") == base + "/companion" and o.get("title") == "Companion test"
                and o.get("loading") is False):
            bad.append(f"open: {o}")
        if not (rd and rd.get("ok") and "NEOX companion page" in rd.get("text", "") and len(rd.get("links", [])) >= 3):
            bad.append(f"read: {rd}")
        if not (cl and cl.get("ok") and cl.get("url") == base + "/companion2" and cl.get("title") == "Companion two"):
            bad.append(f"click: {cl}")
        if not (bk and bk.get("ok") and bk.get("url") == base + "/companion"):
            bad.append(f"back: {bk}")
        if not (amb and amb.get("error") == "ambiguous" and len(amb.get("candidates", [])) == 2):
            bad.append(f"click on two links with the same label: {amb}")
        if not (nf and nf.get("error") == "not-found"):
            bad.append(f"click on a missing label: {nf}")
        if not args.offline:
            se = rest[0]
            if not (se and se.get("ok") and se.get("engine") in ENGINES and str(se.get("url", "")).startswith("https://")):
                bad.append(f"search: {se}")
    # leave NEOX as it was: companion not allowed, test add-on gone
    d.go(ext_page(d, "panel/panel.html"))
    page_message(d, {"type": "allowCompanion", "allowed": False})
    d.s("POST", "/moz/addon/uninstall", {"id": COMPANION_ID})
    check("companion", not bad, "; ".join(bad)[:900] if bad else
          f"not allowed until allowed; hello, open, read, click, back{'' if args.offline else ', search'}; "
          "bad addresses refused; private windows untouched")


def check_home(d: Driver) -> None:
    home = ext_page(d, "home/home.html")
    d.context("chrome")
    urls = d.run("""
        const {AboutNewTab} = ChromeUtils.importESModule("resource:///modules/AboutNewTab.sys.mjs");
        const {HomePage} = ChromeUtils.importESModule("resource:///modules/HomePage.sys.mjs");
        return {newtab: AboutNewTab.newTabURL, home: HomePage.get()};""")
    d.context("content")
    d.go(home)
    read = lambda: d.run("""
        const c = document.getElementById("chooser"), q = document.getElementById("q");
        const names = [...document.querySelectorAll("#engines button, #engines [data-id]")].map((e) => e.textContent);
        return q && c ? {title: document.title, chooser: !c.hidden, engines: names.join(" | ")} : null;""")
    # the chooser starts hidden and appears once NEOX's add-on has sent its state
    page = wait_for(lambda: (lambda p: p if p and p["chooser"] and p["engines"] else None)(read()), 30) or read()
    ok = urls["newtab"] == home and urls["home"] == home and bool(page) and page["chooser"]
    check("home", ok, f"new tab {urls['newtab'] == home}, home page {urls['home'] == home}, page {page}")


def check_gpc(d: Driver, base: str) -> None:
    d.context("content")
    d.go(base + "/gpc")
    js = d.run("return navigator.globalPrivacyControl;")
    hdr = Pages.seen.get("/gpc", {}).get("sec-gpc")
    check("gpc", js is True and hdr == "1", f"navigator.globalPrivacyControl={js}, Sec-GPC={hdr!r}")


CANVAS = """const c = document.createElement("canvas"); c.width = 220; c.height = 60;
  const x = c.getContext("2d"); x.textBaseline = "top"; x.font = "16px sans-serif"; x.fillStyle = "#f60";
  x.fillRect(10, 10, 100, 30); x.fillStyle = "#069"; x.fillText("NEOX fingerprint 123", 4, 20);
  return c.toDataURL();"""


def set_pref(d: Driver, name: str, value) -> None:
    d.context("chrome")
    d.run("""const [n, v] = arguments;
        if (v === null) Services.prefs.clearUserPref(n);
        else if (typeof v === "boolean") Services.prefs.setBoolPref(n, v);
        else if (typeof v === "number") Services.prefs.setIntPref(n, v);
        else Services.prefs.setStringPref(n, v);""", name, value)


def check_canvas(d: Driver, base: str) -> None:
    # Gecko adds per-site noise to what a canvas reads back: the same drawing reads back differently
    # on two sites, and the same on both once the protection (and its baseline part) is off
    other = base.replace("127.0.0.1", "localhost")

    def readouts(tag: str) -> tuple[str, str]:
        d.context("content")
        d.go(f"{base}/canvas?{tag}")
        a = d.run(CANVAS)
        d.go(f"{other}/canvas?{tag}")
        return a, d.run(CANVAS)

    on = readouts("on")
    prefs = ["privacy.fingerprintingProtection", "privacy.baselineFingerprintingProtection"]
    for p in prefs:
        set_pref(d, p, False)
    try:
        off = readouts("off")
    finally:
        for p in prefs:
            set_pref(d, p, None)
    ok = on[0] != on[1] and off[0] == off[1]
    check("canvas", ok, "per-site noise on, identical readouts with it off" if ok
          else f"protected differ: {on[0] != on[1]}, unprotected equal: {off[0] == off[1]}")


# Shields swaps some trackers for a harmless stand-in that still "loads" (uBlock Origin's
# googletagmanager_gtm.js for Google Tag Manager); the real script defines google_tag_data, the stand-in doesn't
SCRIPTS = """const load = (u) => new Promise((res) => { const s = document.createElement("script");
  s.src = u; s.onload = () => res("loaded"); s.onerror = () => res("blocked"); document.head.appendChild(s); });
  const out = {}; for (const u of arguments[0]) out[u] = await load(u);
  for (const u of arguments[0]) if (u.includes("googletagmanager.com") && out[u] === "loaded"
      && window.google_tag_data === undefined) out[u] = "stand-in";
  return out;"""
STOPPED = ("blocked", "stand-in")


def check_shields(d: Driver, base: str) -> None:
    # Gecko's own tracking protection blocks these trackers too; turn it off so only Shields is tested
    etp = ["privacy.trackingprotection.enabled", "privacy.trackingprotection.pbmode.enabled",
           "privacy.trackingprotection.socialtracking.enabled", "privacy.trackingprotection.cryptomining.enabled",
           "privacy.trackingprotection.fingerprinting.enabled"]
    for p in etp:
        set_pref(d, p, False)
    try:
        def attempt():
            d.context("content")
            d.go(base + "/shields")
            r = d.run(SCRIPTS, TRACKERS + [CDN])
            return r if all(r[t] in STOPPED for t in TRACKERS) and r[CDN] == "loaded" else None
        r = wait_for(attempt, 60, 5)       # Shields loads its filter lists on first start
        if not r:
            d.context("content")
            r = d.run(SCRIPTS, TRACKERS + [CDN])
            check("shields", False, f"{r}")
        else:
            check("shields", True, f"trackers stopped ({', '.join(r[t] for t in TRACKERS)}), the CDN library loaded")
    finally:
        for p in etp:
            set_pref(d, p, None)


def check_https(d: Driver) -> None:
    d.context("content")
    try:
        d.go("http://example.com/")
        url = d.where()
    except WebDriverError as e:
        url = f"error {e}"
    check("https", url.startswith("https://example.com"), f"http://example.com/ became {url}")


def check_vpn(d: Driver) -> None:
    d.context("content")
    d.go(ext_page(d, "home/home.html"))
    st = wait_for(lambda: page_message(d, {"type": "state"})["vpn"].get("available") and
                  page_message(d, {"type": "state"}), 20, 2) or page_message(d, {"type": "state"})
    vpn = st["vpn"]
    r = page_message(d, {"type": "vpn", "method": "providers"})
    ok = vpn.get("available") is True and r.get("ok") is not False
    check("vpn", ok, f"panel state {vpn}, providers {str(r)[:160]}")


def check_tor(d: Driver) -> None:
    d.context("content")
    d.go(ext_page(d, "home/home.html"))
    before = set(d.s("GET", "/window/handles"))
    page_message(d, {"type": "torWindow"}, timeout=240)
    st = wait_for(lambda: (lambda s: s if s["tor"]["state"] in ("on", "error") else None)(
        page_message(d, {"type": "state"})), 200, 5) or page_message(d, {"type": "state"})
    tor = st["tor"]
    if tor["state"] != "on":
        check("tor", False, f"Tor did not start: {tor}")
        return
    new = [h for h in d.s("GET", "/window/handles") if h not in before]
    if not new:
        check("tor", False, "no private window opened")
        return
    main = d.s("GET", "/window")
    d.s("POST", "/window", {"handle": new[0]})
    d.context("content")
    try:
        d.go("https://check.torproject.org/api/ip")
        body = d.run("return document.body.innerText;")
    except WebDriverError as e:
        body = f"error {e}"
    d.s("DELETE", "/window")
    d.s("POST", "/window", {"handle": main})
    try:
        is_tor = json.loads(body).get("IsTor") is True
    except ValueError:
        is_tor = False
    check("tor", is_tor, f"Tor on port {tor['port']}; check.torproject.org says {body.strip()[:80]}")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--app", required=True, help="the NEOX binary (neox, neox.exe, NEOX.app/Contents/MacOS/neox)")
    ap.add_argument("--geckodriver", default=shutil.which("geckodriver") or "geckodriver")
    ap.add_argument("--version", default=os.environ.get("NEOX_VERSION", "0.1.1"))
    ap.add_argument("--gecko", default="153.", help="Gecko version prefix to expect")
    ap.add_argument("--headless", action="store_true")
    ap.add_argument("--expect-vpn", action="store_true")
    ap.add_argument("--expect-tor", action="store_true")
    ap.add_argument("--offline", action="store_true", help="skip the checks that need the internet")
    args = ap.parse_args()

    srv, base = serve()
    port = free_port()
    log = tempfile.NamedTemporaryFile("w+", suffix="-geckodriver.log", delete=False)
    gd = subprocess.Popen([args.geckodriver, "--port", str(port), "--log", "info",
                           # chrome-context checks (names, prefs, search, add-ons) need it
                           "--allow-system-access"], stdout=log, stderr=subprocess.STDOUT)
    d = Driver(f"http://127.0.0.1:{port}")
    try:
        if not wait_for(lambda: _up(d), 30, 0.5):
            print("geckodriver did not start")
            return 1
        caps = d.start({"moz:firefoxOptions": {
            "binary": os.path.abspath(args.app),
            "args": ["-headless"] if args.headless else [],
            # geckodriver turns these off for testing; NEOX's Shields come from the distribution folder
            # the JSON viewer would wrap check.torproject.org's answer in its own page; the tor
            # check reads the raw JSON
            "prefs": {"extensions.installDistroAddons": True, "extensions.autoDisableScopes": 15,
                      "devtools.jsonview.enabled": False},
        }})
        print(f"started {caps.get('browserName')} {caps.get('browserVersion')} on {caps.get('platformName')}")
        steps = [lambda: check_app(d, args), lambda: check_prefs(d), lambda: check_search(d),
                 lambda: check_addons(d), lambda: check_home(d), lambda: check_gpc(d, base),
                 lambda: check_canvas(d, base), lambda: check_companion(d, base, args)]
        if not args.offline:
            steps += [lambda: check_shields(d, base), lambda: check_https(d)]
        if args.expect_vpn:
            steps.append(lambda: check_vpn(d))
        if args.expect_tor and not args.offline:
            steps.append(lambda: check_tor(d))
        for i, step in enumerate(steps):
            try:
                step()
            except (WebDriverError, OSError, KeyError, TypeError, ValueError) as e:
                check(f"step{i + 1}", False, f"{type(e).__name__}: {e}")
    except (WebDriverError, OSError) as e:
        check("start", False, str(e))
    finally:
        d.quit()
        gd.terminate()
        try:
            gd.wait(20)
        except subprocess.TimeoutExpired:
            gd.kill()
        srv.shutdown()
    failed = [n for n, ok, _ in results if not ok]
    print(f"\n{len(results) - len(failed)} of {len(results)} checks passed")
    if failed:
        log.seek(0)
        print("---- geckodriver log (last 60 lines)")
        print("".join(log.readlines()[-60:]))
    return 1 if failed else 0


def _up(d: Driver) -> bool:
    try:
        return bool(d.call("GET", "/status", timeout=2).get("ready", True))
    except (OSError, WebDriverError, ValueError):
        return False


if __name__ == "__main__":
    sys.exit(main())

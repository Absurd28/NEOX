// Unit tests for NEOX's add-on logic (no browser needed): node --test tests/unit
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const path = require("node:path");

const lib = (name) => require(path.join(__dirname, "../../shared/addon/lib", name));
const search = lib("search.js");
const route = lib("route.js");
const companion = lib("companion.js");
const list = require("../../shared/search.json");

test("search list: five engines, Startpage default, no DuckDuckGo", () => {
  assert.deepEqual(list.engines.map((e) => e.id), ["startpage", "brave", "mojeek", "qwant", "ecosia"]);
  assert.equal(list.default, "startpage");
  for (const e of list.engines) {
    assert.match(e.search, /^https:\/\//);
    assert.doesNotMatch(JSON.stringify(e).toLowerCase(), /duckduckgo|ddg/);
  }
});

test("address or search", () => {
  for (const a of ["example.com", "example.com/a?b=c", "http://localhost:8080", "192.168.1.2", "sub.domain.co.uk"]) {
    assert.ok(search.isAddress(a), a);
  }
  for (const s of ["hello world", "neox", "what is 2+2", "", "  "]) {
    assert.ok(!search.isAddress(s), s);
  }
  assert.equal(search.toAddress("example.com"), "https://example.com");
  assert.equal(search.toAddress("localhost:3000"), "http://localhost:3000");
  assert.equal(search.toAddress("10.0.0.1/x"), "http://10.0.0.1/x");
  assert.equal(search.toAddress("http://plain.example"), "http://plain.example");
});

test("search URLs use the chosen engine, and fall back to the default", () => {
  assert.equal(search.resolve(list, "brave", "gecko engine"), "https://search.brave.com/search?q=gecko+engine");
  assert.equal(search.resolve(list, "nope", "a b"), "https://www.startpage.com/sp/search?q=a+b");
  assert.equal(search.resolve(list, "mojeek", "example.org"), "https://example.org");
});

const off = { tor: { mode: false, state: "off" }, vpn: { held: false } };

test("routing: plain browsing goes direct", () => {
  assert.deepEqual(route.decide({ url: "https://example.com", incognito: false }, off), route.DIRECT);
});

test("routing: private windows use Tor, and fail closed while Tor is not ready", () => {
  const starting = { ...off, tor: { mode: true, state: "starting" } };
  const on = { ...off, tor: { mode: true, state: "on", port: 9155 } };
  assert.deepEqual(route.decide({ url: "https://example.com", incognito: true }, starting), route.BLOCKED);
  assert.deepEqual(route.decide({ url: "https://example.com", incognito: true }, on),
    { type: "socks", host: "127.0.0.1", port: 9155, proxyDNS: true });
  // normal windows are not sent through Tor
  assert.deepEqual(route.decide({ url: "https://example.com", incognito: false }, on), route.DIRECT);
});

test("routing: VPN proxy, and the kill switch holds pages when it drops", () => {
  const vpn = { ...off, vpn: { proxy: { host: "127.0.0.1", port: 1080 }, held: false } };
  const held = { ...off, vpn: { held: true } };
  assert.deepEqual(route.decide({ url: "https://example.com", incognito: false }, vpn),
    { type: "socks", host: "127.0.0.1", port: 1080, proxyDNS: true });
  assert.deepEqual(route.decide({ url: "https://example.com", incognito: false }, held), route.BLOCKED);
});

test("routing: this computer always goes direct", () => {
  const held = { tor: { mode: true, state: "off" }, vpn: { held: true } };
  for (const u of ["http://localhost:8000", "http://127.0.0.1/", "http://[::1]:5000/", "http://app.localhost/"]) {
    assert.deepEqual(route.decide({ url: u, incognito: true }, held), route.DIRECT, u);
  }
  assert.ok(!route.isLocal("not a url"));
});

const AIRA = "aira@airux.os";
const ALL = companion.COMMANDS;
const h = (m, available = ALL, allowed = true) => companion.handle(m, AIRA, allowed, "0.1.1", available);

test("companion hook: ignores strangers and needs the user's allow", () => {
  assert.equal(companion.handle({ type: "hello" }, "someone@else", true, "0.1.1", ALL), null);
  assert.equal(companion.handle({ type: "open", url: "https://example.com/" }, "someone@else", true, "0.1.1", ALL), null);
  assert.deepEqual(h({ type: "hello" }, ALL, false), { ok: false, error: "companion-not-allowed", protocol: 1 });
  assert.deepEqual(h({ type: "open", url: "https://example.com/" }, ALL, false),
    { ok: false, error: "companion-not-allowed", protocol: 1 });
  assert.equal(h({ type: "rm -rf" }).error, "unknown-command");
  for (const m of [null, "text", 42, [], ["hello"]]) assert.equal(h(m).error, "bad-message");
});

test("companion hook: hello lists what this NEOX runs (desktop all five, Android none)", () => {
  assert.deepEqual(h({ type: "hello" }), { ok: true, neox: "0.1.1", protocol: 1, commands: ["open", "search", "read", "click", "back"] });
  assert.deepEqual(h({ type: "hello" }, []), { ok: true, neox: "0.1.1", protocol: 1, commands: [] });
  for (const c of ALL) assert.equal(h({ type: c, url: "https://example.com/", query: "q", target: "t" }, []).error, "not-available");
});

test("companion hook: commands are checked before they run", () => {
  assert.deepEqual(h({ type: "open", url: "https://example.com/a?b=1" }), { run: { type: "open", url: "https://example.com/a?b=1" } });
  assert.deepEqual(h({ type: "open", url: "example.com/x" }), { run: { type: "open", url: "https://example.com/x" } });
  assert.deepEqual(h({ type: "open", url: "localhost:8080/x" }), { run: { type: "open", url: "http://localhost:8080/x" } });
  assert.deepEqual(h({ type: "open", url: "http://192.168.1.2" }), { run: { type: "open", url: "http://192.168.1.2/" } });
  // never anything but the web: no files, browser pages, add-on pages or scripts
  for (const url of ["file:///etc/passwd", "about:config", "javascript:alert(1)", "moz-extension://x/panel.html",
                     "data:text/html,hi", "chrome://browser/content/browser.xhtml", "view-source:https://a.com",
                     "", "   ", "two words", "nodots", 7, null, undefined, "https://" + "a".repeat(5000) + ".com"]) {
    assert.equal(h({ type: "open", url }).error, "bad-argument", String(url).slice(0, 40));
  }
  assert.deepEqual(h({ type: "search", query: "  flights   to Pune " }), { run: { type: "search", query: "flights to Pune" } });
  for (const query of ["", "  ", 5, null, "x".repeat(501)]) assert.equal(h({ type: "search", query }).error, "bad-argument");
  assert.deepEqual(h({ type: "click", target: "More information" }), { run: { type: "click", target: "More information" } });
  for (const target of ["", 3, null, "x".repeat(201)]) assert.equal(h({ type: "click", target }).error, "bad-argument");
  assert.deepEqual(h({ type: "read" }), { run: { type: "read" } });
  assert.deepEqual(h({ type: "back" }), { run: { type: "back" } });
});

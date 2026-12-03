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

test("companion hook: ignores strangers, needs the user's allow, runs no commands yet", () => {
  assert.equal(companion.handle({ type: "hello" }, "someone@else", true, "0.1.0"), null);
  assert.deepEqual(companion.handle({ type: "hello" }, "aira@airux.os", false, "0.1.0"),
    { ok: false, error: "companion-not-allowed", protocol: 1 });
  assert.deepEqual(companion.handle({ type: "hello" }, "aira@airux.os", true, "0.1.0"),
    { ok: true, neox: "0.1.0", protocol: 1, commands: [] });
  for (const c of companion.COMMANDS) {
    assert.equal(companion.handle({ type: c }, "aira@airux.os", true, "0.1.0").error, "not-available");
  }
  assert.equal(companion.handle({ type: "rm -rf" }, "aira@airux.os", true, "0.1.0").error, "unknown-command");
  assert.equal(companion.handle(null, "aira@airux.os", true, "0.1.0").error, "bad-message");
});

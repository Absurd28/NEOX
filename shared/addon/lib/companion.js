/* NEOX companion hook: the one place where a companion app (such as AIRA) can connect.
 *
 * A companion is another add-on whose id is on COMPANION_IDS and that the user has allowed in NEOX's
 * panel. It learns NEOX's version and the commands this NEOX runs with "hello"; on desktop NEOX runs
 * open, search, read, click and back in the user's normal windows (never private ones), and the
 * background (background/main.js) does the work. Android lists no commands yet. With no companion,
 * nothing here does anything. Protocol: docs/COMPANION.md.
 *
 * handle() only checks a message. It returns null (not a companion: ignore it), an answer to send
 * back as it is, or { run: {...} } with the checked command for the background to run.
 */
"use strict";

(function (root) {
  const PROTOCOL = 1;
  // ids reserved for companions that NEOX will accept; nothing else is ever answered
  const COMPANION_IDS = ["aira@airux.os"];
  const COMMANDS = ["open", "search", "read", "click", "back"];
  const MAX_QUERY = 500;
  const MAX_TARGET = 200;
  const MAX_URL = 4096;

  // a web address the companion may open: http(s) only, so never file:, about:, javascript: or an
  // add-on's own pages; "example.com/x" becomes https://example.com/x
  function webUrl(value) {
    if (typeof value !== "string") return null;
    const v = value.trim();
    if (!v || v.length > MAX_URL || /\s/.test(v)) return null;
    const hasScheme = /^[a-z][a-z0-9+.-]*:\/\//i.test(v) || /^[a-z][a-z0-9+.-]*:[^0-9]/i.test(v);
    let u;
    // like the address box (lib/search.js): this computer and bare IP addresses start as http
    const plain = /^(localhost|\d{1,3}(\.\d{1,3}){3})([:/]|$)/i.test(v);
    try { u = new URL(hasScheme ? v : (plain ? "http://" : "https://") + v); } catch (_) { return null; }
    if (u.protocol !== "https:" && u.protocol !== "http:") return null;
    if (!u.hostname || (!hasScheme && !u.hostname.includes(".") && u.hostname !== "localhost")) return null;
    return u.toString();
  }

  function text(value, max) {
    if (typeof value !== "string") return null;
    const t = value.replace(/\s+/g, " ").trim();
    return t && t.length <= max ? t : null;
  }

  const bad = (detail) => ({ ok: false, error: "bad-argument", detail });

  function handle(message, senderId, allowed, version, available = []) {
    if (!COMPANION_IDS.includes(senderId)) return null;                // not a companion: ignore
    if (!allowed) return { ok: false, error: "companion-not-allowed", protocol: PROTOCOL };
    if (!message || typeof message !== "object" || Array.isArray(message)) return { ok: false, error: "bad-message" };
    const type = message.type;
    if (type === "hello") {
      return { ok: true, neox: version, protocol: PROTOCOL, commands: COMMANDS.filter((c) => available.includes(c)) };
    }
    if (!COMMANDS.includes(type)) return { ok: false, error: "unknown-command" };
    if (!available.includes(type)) {
      return { ok: false, error: "not-available", detail: `NEOX ${version} does not run "${type}" here.` };
    }
    switch (type) {
      case "open": {
        const url = webUrl(message.url);
        return url ? { run: { type, url } } : bad("url must be a web address (http or https)");
      }
      case "search": {
        const query = text(message.query, MAX_QUERY);
        return query ? { run: { type, query } } : bad(`query must be text of 1 to ${MAX_QUERY} characters`);
      }
      case "click": {
        const target = text(message.target, MAX_TARGET);
        return target ? { run: { type, target } } : bad(`target must be text of 1 to ${MAX_TARGET} characters`);
      }
      default:
        return { run: { type } };                                          // read, back
    }
  }

  const api = { PROTOCOL, COMPANION_IDS, COMMANDS, webUrl, handle };
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.NeoxCompanion = api;
})(typeof globalThis !== "undefined" ? globalThis : this);

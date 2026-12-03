/* NEOX companion hook: the place where a companion app (for example AIRA, later) can connect.
 *
 * NEOX 0.1 ships the hook only. A companion is another add-on whose id is on COMPANION_IDS and
 * that the user has allowed in NEOX's panel. It may say hello and learn NEOX's version and the
 * protocol it speaks; page commands (docs/COMPANION.md) are answered with "not available" until a
 * later NEOX turns them on. With no companion, nothing here does anything.
 */
"use strict";

(function (root) {
  const PROTOCOL = 1;
  // ids reserved for companions that NEOX will accept; nothing else is ever answered
  const COMPANION_IDS = ["aira@airux.os"];
  const COMMANDS = ["open", "search", "read", "click", "back"];

  function handle(message, senderId, allowed, version) {
    if (!COMPANION_IDS.includes(senderId)) return null;                // not a companion: ignore
    if (!allowed) return { ok: false, error: "companion-not-allowed", protocol: PROTOCOL };
    if (!message || typeof message !== "object") return { ok: false, error: "bad-message" };
    if (message.type === "hello") {
      return { ok: true, neox: version, protocol: PROTOCOL, commands: [] };
    }
    if (COMMANDS.includes(message.type)) {
      return { ok: false, error: "not-available", detail: `NEOX ${version} does not run companion commands yet.` };
    }
    return { ok: false, error: "unknown-command" };
  }

  const api = { PROTOCOL, COMPANION_IDS, COMMANDS, handle };
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.NeoxCompanion = api;
})(typeof globalThis !== "undefined" ? globalThis : this);

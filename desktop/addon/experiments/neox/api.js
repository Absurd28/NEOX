/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

/* NEOX's privileged API for its built-in add-on (desktop only).
 *
 *  - setDefaultSearch: the engine the user picked in NEOX's chooser becomes the default for the
 *    address bar, in normal and private windows.
 *  - torStart / torStop / torStatus: NEOX runs its own Tor (bundled with NEOX, or the system's
 *    tor on Linux), only while a private window with Tor is open. Tor's SOCKS port is on
 *    127.0.0.1; NEOX's add-on routes private windows through it. __OwningControllerProcess makes
 *    Tor exit if NEOX does.
 *  - shieldsInPrivate: Shields (uBlock Origin) also works in private windows. Done once, the way
 *    about:addons does it, so the user can still turn it off there.
 */
"use strict";

/* global ExtensionAPI, Services, ChromeUtils, PathUtils, IOUtils, Ci, WebExtensionPolicy */

const lazy = {};
ChromeUtils.defineESModuleGetters(lazy, {
  AddonManager: "resource://gre/modules/AddonManager.sys.mjs",
  AppConstants: "resource://gre/modules/AppConstants.sys.mjs",
  ExtensionPermissions: "resource://gre/modules/ExtensionPermissions.sys.mjs",
  ExtensionUtils: "resource://gre/modules/ExtensionUtils.sys.mjs",
  SearchService: "moz-src:///toolkit/components/search/SearchService.sys.mjs",
  Subprocess: "resource://gre/modules/Subprocess.sys.mjs",
  // experiment scripts have no setTimeout of their own (Gecko's ext-*.js import it the same way)
  setTimeout: "resource://gre/modules/Timer.sys.mjs",
});

const SHIELDS_ID = "uBlock0@raymondhill.net";
const SHIELDS_PRIVATE_DONE = "neox.shields.privateGranted";
const TOR_PORTS = [9155, 9156, 9157, 9158, 9159];
const TOR_TIMEOUT_MS = 180000;
let tor = { state: "off", port: null, proc: null, starting: null, error: null };

function fail(message) {
  return new lazy.ExtensionUtils.ExtensionError(message);
}

async function exists(path) {
  try { return await IOUtils.exists(path); } catch (_) { return false; }
}

async function findTor() {
  const win = lazy.AppConstants.platform === "win";
  const bin = Services.dirsvc.get("GreBinD", Ci.nsIFile).path;
  const candidates = [PathUtils.join(bin, "tor", win ? "tor.exe" : "tor")];
  if (!win) candidates.push("/usr/bin/tor", "/usr/sbin/tor", "/usr/local/bin/tor", "/opt/homebrew/bin/tor");
  for (const c of candidates) {
    if (await exists(c)) return c;
  }
  return null;
}

async function launch(exe, port, dataDir) {
  const dir = PathUtils.parent(exe);
  // NEOX's own Tor carries its GeoIP files next to it; a system tor knows where its own are
  const geoip = [];
  if (await exists(PathUtils.join(dir, "geoip"))) {
    geoip.push("--GeoIPFile", PathUtils.join(dir, "geoip"), "--GeoIPv6File", PathUtils.join(dir, "geoip6"));
  }
  const proc = await lazy.Subprocess.call({
    command: exe,
    arguments: [
      ...geoip,
      "--SocksPort", `127.0.0.1:${port} IsolateSOCKSAuth`,
      "--DataDirectory", dataDir,
      "--ClientOnly", "1",
      "--AvoidDiskWrites", "1",
      "--__OwningControllerProcess", String(Services.appinfo.processID),
      "--Log", "notice stdout",
    ],
    environment: { LD_LIBRARY_PATH: dir, DYLD_LIBRARY_PATH: dir },
    environmentAppend: true,
    stderr: "stdout",
  });
  // read Tor's log until it can carry traffic, gives up, or exits
  let log = "";
  const deadline = Date.now() + TOR_TIMEOUT_MS;
  for (;;) {
    const timeLeft = deadline - Date.now();
    if (timeLeft <= 0) { proc.kill(); throw fail("Tor did not connect within 3 minutes."); }
    const chunk = await Promise.race([
      proc.stdout.readString(),
      new Promise((r) => lazy.setTimeout(() => r(null), timeLeft)),
    ]);
    if (chunk === null) continue;
    if (chunk === "") {                               // Tor exited
      const busy = /Could not bind|Address already in use/i.test(log);
      throw Object.assign(fail(busy ? "port busy" : "Tor stopped: " + lastProblem(log)), { busy });
    }
    log = (log + chunk).slice(-8000);
    if (/Bootstrapped 100%/.test(log)) return proc;
  }
}

function lastProblem(log) {
  const lines = log.split("\n").filter((l) => /\[(err|warn)\]/.test(l));
  return (lines.pop() || "no reason given").replace(/^.*\[(err|warn)\]\s*/, "").trim();
}

async function startTor() {
  const exe = await findTor();
  if (!exe) throw fail("Tor is not included in this copy of NEOX.");
  const dataDir = PathUtils.join(PathUtils.profileDir, "neox-tor");
  await IOUtils.makeDirectory(dataDir, { ignoreExisting: true, permissions: 0o700 });
  for (const port of TOR_PORTS) {
    try {
      const proc = await launch(exe, port, dataDir);
      tor = { state: "on", port, proc, starting: null, error: null };
      proc.wait().then(() => { if (tor.proc === proc) tor = { state: "off", port: null, proc: null, starting: null, error: "Tor stopped." }; });
      return { state: "on", port };
    } catch (e) {
      if (!e.busy) throw e;
    }
  }
  throw fail("Tor could not find a free port (9155-9159).");
}

this.neox = class extends ExtensionAPI {
  onShutdown() {
    if (tor.proc) { try { tor.proc.kill(); } catch (_) {} }
  }

  getAPI() {
    return {
      neox: {
        async appInfo() {
          return {
            os: lazy.AppConstants.platform,
            version: Services.prefs.getStringPref("neox.version", ""),
            gecko: Services.appinfo.platformVersion,
          };
        },

        async setDefaultSearch(engineName) {
          await lazy.SearchService.init();
          const engine = lazy.SearchService.getEngineByName(engineName);
          if (!engine) throw fail(`NEOX has no search engine called ${engineName}.`);
          const reason = lazy.SearchService.CHANGE_REASON.USER;
          await lazy.SearchService.setDefault(engine, reason);
          await lazy.SearchService.setDefaultPrivate(engine, reason);
          return true;
        },

        async torStart() {
          if (tor.state === "on") return { state: "on", port: tor.port };
          if (!tor.starting) {
            tor.state = "starting";
            tor.starting = startTor().catch((e) => {
              tor = { state: "error", port: null, proc: null, starting: null, error: e.message };
              throw e;
            });
          }
          return tor.starting;
        },

        async torStop() {
          if (tor.proc) { try { tor.proc.kill(); } catch (_) {} }
          tor = { state: "off", port: null, proc: null, starting: null, error: null };
          return { state: "off" };
        },

        async torStatus() {
          return { state: tor.state, port: tor.port, error: tor.error };
        },

        async shieldsInPrivate() {
          if (Services.prefs.getBoolPref(SHIELDS_PRIVATE_DONE, false)) return { changed: false };
          const addon = await lazy.AddonManager.getAddonByID(SHIELDS_ID);
          if (!addon) return { changed: false, installed: false };
          const policy = WebExtensionPolicy.getByID(SHIELDS_ID);
          await lazy.ExtensionPermissions.add(SHIELDS_ID,
            { permissions: ["internal:privateBrowsingAllowed"], origins: [] }, policy && policy.extension);
          Services.prefs.setBoolPref(SHIELDS_PRIVATE_DONE, true);
          if (addon.isActive) await addon.reload();
          return { changed: true };
        },
      },
    };
  }
};

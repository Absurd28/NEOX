/* NEOX platform layer: the few things the add-on asks of the app it runs in.
 *
 *  desktop  NEOX's privileged "neox" API (desktop/addon/experiments): default search engine and
 *           NEOX's own Tor process. The Linux VPN is reached through the native host org.neox.vpn.
 *  android  the NEOX app, through GeckoView's native port "neox": search choice, Tor and VPN state
 *           all live in the app; it tells the add-on where to send traffic.
 */
"use strict";

const NeoxPlatform = (() => {
  const desktop = typeof browser.neox === "object" && browser.neox !== null;
  const listeners = new Set();
  let appPort = null;

  function emit(state) { for (const fn of listeners) { try { fn(state); } catch (e) { console.error(e); } } }

  // ---------------------------------------------------------------- Android: the app's port
  function androidPort() {
    if (appPort) return appPort;
    appPort = browser.runtime.connectNative("neox");
    appPort.onMessage.addListener((m) => { if (m && m.type === "state") emit(m); });
    appPort.onDisconnect.addListener(() => { appPort = null; });
    appPort.postMessage({ type: "hello" });
    return appPort;
  }

  return {
    kind: desktop ? "desktop" : "android",

    onAppState(fn) { listeners.add(fn); if (!desktop) androidPort(); },

    async info() {
      if (desktop) return browser.neox.appInfo();
      return { os: "android", version: browser.runtime.getManifest().version };
    },

    async setDefaultSearch(engine) {
      if (desktop) return browser.neox.setDefaultSearch(engine.name);
      androidPort().postMessage({ type: "setSearch", id: engine.id });
      return true;
    },

    // Tor: resolves to { state: "on", port } once Tor can carry traffic, or throws
    async torStart() {
      if (desktop) return browser.neox.torStart();
      androidPort().postMessage({ type: "tor", action: "start" });
      return { state: "starting" };          // the app reports "on" through a state message
    },
    async torStop() {
      if (desktop) return browser.neox.torStop();
      androidPort().postMessage({ type: "tor", action: "stop" });
      return { state: "off" };
    },
    // Android: tell the app which routing state is now in force, so it reloads tabs only after
    // requests really go through Tor (desktop: nothing to do)
    applied(state) {
      if (desktop) return;
      androidPort().postMessage({ type: "applied", tor: { mode: state.tor.mode, state: state.tor.state, port: state.tor.port } });
    },

    async torStatus() {
      if (desktop) return browser.neox.torStatus();
      androidPort().postMessage({ type: "tor", action: "status" });
      return { state: "unknown" };
    },
  };
})();

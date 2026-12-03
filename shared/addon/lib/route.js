/* NEOX routing: where each request goes. Pure, so it can be tested without a browser.
 *
 *  - Private windows go through Tor while Tor mode is on. If Tor is not ready yet (or stopped),
 *    they go nowhere: a dead proxy, never the plain internet ("fails closed").
 *  - With the VPN on for "only NEOX", every other request goes through the VPN's SOCKS proxy. If
 *    the VPN drops, NEOX keeps holding pages back until the user turns the VPN off (kill switch).
 *  - This computer's own addresses (localhost) always go direct.
 */
"use strict";

(function (root) {
  const DIRECT = { type: "direct" };
  // nothing listens on port 1: requests sent here fail instead of leaking around the tunnel
  const BLOCKED = { type: "socks", host: "127.0.0.1", port: 1, proxyDNS: true };

  function isLocal(url) {
    let host;
    try { host = new URL(url).hostname; } catch (_) { return false; }
    return host === "localhost" || host === "127.0.0.1" || host === "[::1]" || host === "::1" ||
           host.endsWith(".localhost");
  }

  function socks(p) {
    return { type: "socks", host: p.host, port: p.port, proxyDNS: true };
  }

  /**
   * @param {{url: string, incognito: boolean}} req
   * @param {{tor: {mode: boolean, port?: number, state: string},
   *          vpn: {proxy?: {host: string, port: number}, held: boolean}}} state
   */
  function decide(req, state) {
    if (isLocal(req.url)) return DIRECT;
    if (req.incognito && state.tor.mode) {
      return state.tor.state === "on" && state.tor.port ? socks({ host: "127.0.0.1", port: state.tor.port }) : BLOCKED;
    }
    if (state.vpn.proxy) return socks(state.vpn.proxy);
    if (state.vpn.held) return BLOCKED;
    return DIRECT;
  }

  const api = { decide, isLocal, DIRECT, BLOCKED };
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.NeoxRoute = api;
})(typeof globalThis !== "undefined" ? globalThis : this);

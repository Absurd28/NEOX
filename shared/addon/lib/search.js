/* NEOX search: the providers the user can choose from (search.json, NEOX's own list) and the
 * rules for the address/search box. Pure functions, used by NEOX Home, the background and tests. */
"use strict";

(function (root) {
  // "example.com", "example.com/path", "http://localhost:8080", "192.168.1.2" go to the address;
  // anything with a space, or without a dot, is a search.
  const ADDRESS = /^(https?:\/\/)?(localhost|\d{1,3}(\.\d{1,3}){3}|[\w-]+(\.[\w-]+)*\.[a-z][\w-]*)(:\d+)?(\/\S*)?$/i;

  function isAddress(text) {
    const v = String(text || "").trim();
    return !!v && !/\s/.test(v) && ADDRESS.test(v);
  }

  // this computer and bare IP addresses are usually plain http (and HTTPS-only lets them through);
  // everything else starts as https
  function toAddress(text) {
    const v = String(text).trim();
    if (/^https?:\/\//i.test(v)) return v;
    return (/^(localhost|\d{1,3}(\.\d{1,3}){3})([:/]|$)/i.test(v) ? "http://" : "https://") + v;
  }

  function engineById(list, id) {
    return list.engines.find((e) => e.id === id) || list.engines.find((e) => e.id === list.default);
  }

  function searchUrl(engine, query) {
    const u = new URL(engine.search);
    u.searchParams.set(engine.param, String(query).trim());
    return u.toString();
  }

  // what the box should open for this text, with this engine
  function resolve(list, engineId, text) {
    if (isAddress(text)) return toAddress(text);
    return searchUrl(engineById(list, engineId), text);
  }

  const api = { isAddress, toAddress, engineById, searchUrl, resolve };
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.NeoxSearch = api;
})(typeof globalThis !== "undefined" ? globalThis : this);

// Runs INSIDE the page (world: MAIN) at document start, so it behaves like the page's own code.
//
// Firefox's engine (Gecko) has no fold APIs, but Chromium browsers (Chrome, Vivaldi, ...) do. This
// script recreates the Chromium ones from the state the Android app sends (via fold-bridge.js):
//
//   navigator.devicePosture            .type "continuous" | "folded" (= half-open); 'change' event; onchange
//   matchMedia("(device-posture: folded)")        and "continuous"
//   matchMedia("(horizontal-viewport-segments: 2)")  /  "(vertical-viewport-segments: 2)"
//   @media (device-posture: ...) and (...-viewport-segments: ...) in the page's CSS (re-written, see below)
//   visualViewport.segments            two DOMRects when the hinge splits the screen, else null
//   window.getWindowSegments()         the older Edge-style version of the same (always an array)
//
// Extras for your own site: navigator.devicePosture.posture ("none" | "flat" | "tabletop" | "book"),
// .orientation (the hinge direction), and on <html>: data-device-posture, data-fold-h-segments,
// data-fold-v-segments and the CSS variables --fold-left/-top/-right/-bottom/-width/-height.
//
// NOT possible from a script: env(viewport-segment-*) / env(fold-*) in CSS.
(function () {
  "use strict";
  if (window.__webwrapperFold) return; // once per document
  const STATE_EVENT = "webwrapper-fold";
  const REQUEST_EVENT = "webwrapper-fold-request";

  // ---- the current fold state (updated by messages from the app) -----------------------------
  // hinge is given as fractions (0..1) of the window, so it works at any zoom / desktop mode.
  let state = { type: "continuous", posture: "none", orientation: "none", separating: false, hinge: null };

  const segmented = () => state.separating && state.hinge;
  const horizontalSegments = () => (segmented() && state.orientation === "vertical" ? 2 : 1);
  const verticalSegments = () => (segmented() && state.orientation === "horizontal" ? 2 : 1);

  // ---- navigator.devicePosture ---------------------------------------------------------------
  let onChangeHandler = null;
  class DevicePosture extends EventTarget {
    get type() { return state.type; }
    get posture() { return state.posture; }
    get orientation() { return state.orientation; }
    get onchange() { return onChangeHandler; }
    set onchange(handler) { onChangeHandler = typeof handler === "function" ? handler : null; }
    get [Symbol.toStringTag]() { return "DevicePosture"; }
  }
  const devicePosture = new DevicePosture();
  Object.defineProperty(Object.getPrototypeOf(navigator), "devicePosture", {
    get: function devicePostureGetter() { return devicePosture; },
    enumerable: true,
    configurable: true,
  });
  Object.defineProperty(window, "DevicePosture", { value: DevicePosture, writable: true, configurable: true });

  // ---- visualViewport.segments / getWindowSegments() -----------------------------------------
  function segmentRects() {
    const w = window.innerWidth, h = window.innerHeight, hinge = state.hinge;
    return state.orientation === "vertical"
      ? [new DOMRect(0, 0, hinge.left * w, h), new DOMRect(hinge.right * w, 0, w - hinge.right * w, h)]
      : [new DOMRect(0, 0, w, hinge.top * h), new DOMRect(0, hinge.bottom * h, w, h - hinge.bottom * h)];
  }
  if (window.visualViewport) {
    Object.defineProperty(Object.getPrototypeOf(window.visualViewport), "segments", {
      get: function segments() { return segmented() ? segmentRects() : null; },
      enumerable: true,
      configurable: true,
    });
  }
  window.getWindowSegments = function getWindowSegments() {
    return segmented() ? segmentRects() : [new DOMRect(0, 0, window.innerWidth, window.innerHeight)];
  };

  // ---- matchMedia for the fold media features ------------------------------------------------
  // Gecko doesn't know these features, so we answer queries that mention them ourselves. Queries
  // that also contain ordinary features, like "(min-width: 600px)", still use the real matchMedia.
  const realMatchMedia = window.matchMedia.bind(window);
  const FOLD_FEATURE = /device-posture|viewport-segments/i;

  function featureMatches(name, value) {
    if (name === "device-posture") return state.type === value;
    const count = Number(value);
    return name === "horizontal-viewport-segments" ? horizontalSegments() === count : verticalSegments() === count;
  }

  // One comma-separated item of a media query, e.g. "screen and (device-posture: folded)".
  function matchesOne(item) {
    let text = item.trim();
    let negate = false;
    const prefix = /^(not|only)\s+/i.exec(text);
    if (prefix) { negate = prefix[1].toLowerCase() === "not"; text = text.slice(prefix[0].length); }
    let result = true;
    for (const part of text.split(/\s+and\s+/i)) {
      const t = part.trim();
      const fold = /^\(\s*(device-posture|horizontal-viewport-segments|vertical-viewport-segments)\s*:\s*([^)]+?)\s*\)$/i.exec(t);
      if (fold) result = result && featureMatches(fold[1].toLowerCase(), fold[2].toLowerCase());
      else if (/^(all|screen)$/i.test(t)) continue;
      else if (/^(print|speech)$/i.test(t)) result = false;
      else result = result && realMatchMedia(t).matches;
    }
    return negate ? !result : result;
  }
  const queryMatches = (query) => query.split(",").some(matchesOne);

  const liveLists = []; // WeakRefs to the MediaQueryLists we handed out
  class FoldMediaQueryList extends EventTarget {
    #query; #matches; #handler = null;
    constructor(query) { super(); this.#query = query; this.#matches = queryMatches(query); }
    get matches() { return this.#matches; }
    get media() { return this.#query; }
    get onchange() { return this.#handler; }
    set onchange(handler) { this.#handler = typeof handler === "function" ? handler : null; }
    addListener(callback) { if (callback) this.addEventListener("change", callback); }
    removeListener(callback) { this.removeEventListener("change", callback); }
    get [Symbol.toStringTag]() { return "MediaQueryList"; }
    refresh() {
      const now = queryMatches(this.#query);
      if (now === this.#matches) return;
      this.#matches = now;
      const event = new Event("change");
      event.matches = now;
      event.media = this.#query;
      this.dispatchEvent(event);
      if (this.#handler) this.#handler.call(this, event);
    }
  }
  window.matchMedia = function matchMedia(query) {
    const text = String(query);
    if (!FOLD_FEATURE.test(text)) return realMatchMedia(text);
    const list = new FoldMediaQueryList(text);
    liveLists.push(new WeakRef(list));
    return list;
  };

  // ---- @media rules in the page's own CSS ----------------------------------------------------
  // Gecko throws away `@media (device-posture: folded) {...}` because it doesn't know the feature.
  // So we read the stylesheet text, and add an equivalent rule keyed on attributes on <html>:
  //   @media (device-posture: folded) { .a { ... } }  ->  html[data-device-posture="folded"] { .a { ... } }
  // (uses CSS nesting). Works for <style> elements and for stylesheets the page may fetch (same
  // origin or CORS-enabled). Rules added later with insertRule() are not seen.
  const ATTRIBUTE_FOR = {
    "device-posture": (v) => `[data-device-posture="${v}"]`,
    "horizontal-viewport-segments": (v) => `[data-fold-h-segments="${v}"]`,
    "vertical-viewport-segments": (v) => `[data-fold-v-segments="${v}"]`,
  };

  function rewriteBlock(prelude, inner) {
    // Same selector tricks inside the block: a nested "html"/":root" rule has to become "&".
    const body = inner.replace(/(^|\})(\s*)(?:html|:root)(?=\s*[{,\[.:])/g, "$1$2&");
    const outputs = [];
    for (const item of prelude.split(",")) {
      const text = item.trim();
      if (/^not\s/i.test(text)) continue; // negated queries aren't handled
      let selector = "";
      const others = [];
      for (const part of text.replace(/^only\s+/i, "").split(/\s+and\s+/i)) {
        const fold = /^\(\s*(device-posture|horizontal-viewport-segments|vertical-viewport-segments)\s*:\s*([^)]+?)\s*\)$/i.exec(part.trim());
        if (fold) selector += ATTRIBUTE_FOR[fold[1].toLowerCase()](fold[2].toLowerCase());
        else others.push(part.trim());
      }
      if (!selector) continue;
      const rule = `html${selector} {${body}}`;
      const rest = others.filter((o) => !/^(all|screen)$/i.test(o)).join(" and ");
      outputs.push(rest ? `@media ${rest} {${rule}}` : rule);
    }
    return outputs.join("\n");
  }

  function rewriteStylesheet(css) {
    css = css.replace(/\/\*[\s\S]*?\*\//g, "");
    const finder = /@media\s+([^{]*(?:device-posture|viewport-segments)[^{]*)\{/gi;
    let output = "";
    let match;
    while ((match = finder.exec(css))) {
      const open = finder.lastIndex - 1;
      let depth = 1, i = open + 1;
      while (i < css.length && depth > 0) {
        if (css[i] === "{") depth++;
        else if (css[i] === "}") depth--;
        i++;
      }
      output += rewriteBlock(match[1], css.slice(open + 1, i - 1)) + "\n";
      finder.lastIndex = i;
    }
    return output;
  }

  let polyfillStyle = null;
  const seenSources = new Set();
  function addPolyfillCss(css) {
    if (!css.trim()) return;
    if (!polyfillStyle) {
      polyfillStyle = document.createElement("style");
      polyfillStyle.setAttribute("data-webwrapper-fold", "");
    }
    polyfillStyle.textContent += css;
    if (!polyfillStyle.isConnected) (document.head || document.documentElement).appendChild(polyfillStyle);
  }

  function scanStylesheets() {
    for (const style of document.querySelectorAll("style:not([data-webwrapper-fold])")) {
      const text = style.textContent;
      if (!text || seenSources.has(style) || !FOLD_FEATURE.test(text)) continue;
      seenSources.add(style);
      addPolyfillCss(rewriteStylesheet(text));
    }
    for (const link of document.querySelectorAll('link[rel~="stylesheet"][href]')) {
      if (seenSources.has(link.href)) continue;
      seenSources.add(link.href);
      // force-cache: reuse the copy the browser already downloaded, so this costs no extra traffic.
      fetch(link.href, { cache: "force-cache", credentials: "omit" })
        .then((response) => (response.ok ? response.text() : ""))
        .then((text) => { if (FOLD_FEATURE.test(text)) addPolyfillCss(rewriteStylesheet(text)); })
        .catch(() => {}); // cross-origin stylesheet without CORS: can't read it, skip
    }
  }

  // ---- the page markers: attributes + CSS variables on <html> --------------------------------
  function applyMarkers() {
    const root = document.documentElement;
    if (!root) return;
    root.setAttribute("data-device-posture", state.type);
    root.setAttribute("data-fold-posture", state.posture);
    root.setAttribute("data-fold-h-segments", String(horizontalSegments()));
    root.setAttribute("data-fold-v-segments", String(verticalSegments()));
    const names = ["left", "top", "right", "bottom", "width", "height"];
    if (state.hinge) {
      const w = window.innerWidth, h = window.innerHeight, hinge = state.hinge;
      const values = [hinge.left * w, hinge.top * h, (1 - hinge.right) * w, (1 - hinge.bottom) * h,
        (hinge.right - hinge.left) * w, (hinge.bottom - hinge.top) * h];
      names.forEach((name, i) => root.style.setProperty("--fold-" + name, values[i] + "px"));
    } else {
      names.forEach((name) => root.style.removeProperty("--fold-" + name));
    }
  }

  // ---- receiving state ------------------------------------------------------------------------
  function setState(next) {
    const previousType = state.type;
    state = next;
    applyMarkers();
    if (previousType !== state.type) { // like Chrome, 'change' fires when type changes
      const event = new Event("change");
      devicePosture.dispatchEvent(event);
      if (onChangeHandler) onChangeHandler.call(devicePosture, event);
    }
    // Then the matchMedia lists, oldest first; drop the ones the page no longer references.
    for (const ref of liveLists.slice()) {
      const list = ref.deref();
      if (list) list.refresh(); else liveLists.splice(liveLists.indexOf(ref), 1);
    }
  }

  window.addEventListener(STATE_EVENT, (event) => {
    try { setState(JSON.parse(event.detail)); } catch (e) { /* ignore a malformed message */ }
  });

  // <html> doesn't exist yet at document start; apply the markers as soon as it does.
  if (document.documentElement) applyMarkers();
  else new MutationObserver((_, observer) => {
    if (document.documentElement) { observer.disconnect(); applyMarkers(); }
  }).observe(document, { childList: true });
  document.addEventListener("DOMContentLoaded", () => { applyMarkers(); scanStylesheets(); });
  window.addEventListener("load", scanStylesheets);
  window.addEventListener("resize", applyMarkers);
  // Pick up stylesheets added after load, but only look when a <style>/<link> is actually added.
  let scanTimer = null;
  new MutationObserver((records) => {
    for (const record of records) {
      for (const node of record.addedNodes) {
        if (node.nodeName === "STYLE" || node.nodeName === "LINK") {
          clearTimeout(scanTimer);
          scanTimer = setTimeout(scanStylesheets, 50);
          return;
        }
      }
    }
  }).observe(document, { childList: true, subtree: true });

  Object.defineProperty(window, "__webwrapperFold", { value: true });
  // The bridge may have connected before this script listened (or reconnect); ask it to resend.
  window.dispatchEvent(new Event(REQUEST_EVENT));
})();

// Runs in every page (top frame only).
//
// Gecko (Firefox's engine) does not implement the Device Posture API or Viewport Segments, so a
// page can't tell that a foldable is half-open. The Android app knows (via Jetpack WindowManager)
// and sends the fold state here; this script then exposes it to the page in Chrome-compatible
// shapes, plus CSS variables:
//
//   navigator.devicePosture.type          "continuous" | "folded"   (folded = half-open)
//   navigator.devicePosture.posture       "none" | "flat" | "tabletop" | "book"   (extra)
//   navigator.devicePosture.orientation   "none" | "horizontal" | "vertical"      (hinge direction)
//   navigator.devicePosture 'change' event
//   visualViewport.segments               array of two DOMRects when the hinge splits the screen, else null
//   CSS: --fold-posture, --fold-orientation, --fold-left/-top/-right/-bottom/-width/-height (px)
//
// NOT provided: the CSS `device-posture` media query and env(fold-*) / env(viewport-segment-*).
(function () {
  "use strict";
  try {
    const win = window.wrappedJSObject; // the page's own view of `window`
    let state = { type: "continuous", posture: "none", orientation: "none", separating: false, hinge: null };

    // An EventTarget that lives in the page, so the page's addEventListener works on it.
    const posture = new win.EventTarget();
    const getter = (target, name, fn) =>
      Object.defineProperty(target, name, {
        get: exportFunction(fn, win), // exportFunction lets page code call our function safely
        enumerable: true,
        configurable: true,
      });
    getter(posture, "type", () => state.type);
    getter(posture, "posture", () => state.posture);
    getter(posture, "orientation", () => state.orientation);
    getter(win.navigator, "devicePosture", () => posture);

    // The two screen halves in CSS pixels, or null when the hinge doesn't split the screen.
    const segments = () => {
      if (!state.separating || !state.hinge) return null;
      const w = win.innerWidth, h = win.innerHeight, hinge = state.hinge;
      const rects = state.orientation === "vertical"
        ? [[0, 0, hinge.left * w, h], [hinge.right * w, 0, w - hinge.right * w, h]]
        : [[0, 0, w, hinge.top * h], [0, hinge.bottom * h, w, h - hinge.bottom * h]];
      const out = new win.Array();
      for (const r of rects) out.push(new win.DOMRect(r[0], r[1], r[2], r[3]));
      return out;
    };
    if (win.visualViewport) getter(win.visualViewport, "segments", segments);

    // The same information as CSS variables on <html>, for stylesheets.
    const applyCssVariables = () => {
      const root = document.documentElement;
      if (!root) return;
      const set = (name, value) => root.style.setProperty(name, value);
      set("--fold-posture", state.posture);
      set("--fold-orientation", state.orientation);
      if (state.hinge) {
        const w = window.innerWidth, h = window.innerHeight, hinge = state.hinge;
        set("--fold-left", hinge.left * w + "px");
        set("--fold-top", hinge.top * h + "px");
        set("--fold-right", (1 - hinge.right) * w + "px");
        set("--fold-bottom", (1 - hinge.bottom) * h + "px");
        set("--fold-width", (hinge.right - hinge.left) * w + "px");
        set("--fold-height", (hinge.bottom - hinge.top) * h + "px");
      } else {
        for (const name of ["left", "top", "right", "bottom", "width", "height"]) {
          root.style.removeProperty("--fold-" + name);
        }
      }
    };

    // "webwrapperFold" must match FoldBridge.APP_NAME in the Android code.
    const port = browser.runtime.connectNative("webwrapperFold");
    port.onMessage.addListener((message) => {
      const before = state.type + state.posture + state.orientation;
      state = message;
      applyCssVariables();
      if (before !== state.type + state.posture + state.orientation) {
        posture.dispatchEvent(new win.Event("change"));
      }
    });

    document.addEventListener("DOMContentLoaded", applyCssVariables);
    window.addEventListener("resize", applyCssVariables);
  } catch (e) {
    console.error("Fold bridge failed:", e);
  }
})();

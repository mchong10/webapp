// Diagnostics + fallback. Runs once in the extension's background page.
// It tells the app what permissions the extension really has, and also registers the fold scripts
// a second way (dynamically) in case the manifest-declared content scripts are not being injected.
let latest = null;
let appPort = null;
const pagePorts = new Set();
// Each page's fold-bridge.js connects here; it gets the latest state straight away and every update.
browser.runtime.onConnect.addListener((p) => {
  pagePorts.add(p);
  p.onDisconnect.addListener(() => pagePorts.delete(p));
  if (latest) { try { p.postMessage(latest); } catch (e) {} }
});

// Page scripts report here; pass it on to the app (diagnostics).
browser.runtime.onMessage.addListener((msg) => {
  try { if (appPort) appPort.postMessage({ content: msg }); } catch (e) {}
});

(async () => {
  const info = {};
  try { info.perms = await browser.permissions.getAll(); } catch (e) { info.permsError = String(e); }
  try {
    info.manifestScripts = browser.runtime.getManifest().content_scripts.length;
  } catch (e) { info.manifestError = String(e); }
  const tries = [];
  for (const world of ["MAIN", undefined]) {
    try {
      const opts = { matches: ["<all_urls>"], js: [{ file: "fold-page.js" }], runAt: "document_start" };
      if (world) opts.world = world;
      await browser.contentScripts.register(opts);
      tries.push("register(" + (world || "default") + ") ok");
      break;
    } catch (e) { tries.push("register(" + (world || "default") + ") failed: " + e); }
  }
  info.dynamic = tries;
  info.at = Date.now();
  connectApp();

  // The line to the app can drop (for example when the app restarts the engine side); reconnect.
  function connectApp() {
    try {
      const port = browser.runtime.connectNative("webwrapperBg");
      appPort = port;
      port.postMessage(info);
      port.onMessage.addListener((state) => {
        latest = state;
        for (const p of pagePorts) { try { p.postMessage(state); } catch (e) {} }
      });
      port.onDisconnect.addListener(() => { appPort = null; setTimeout(connectApp, 1000); });
    } catch (e) {
      setTimeout(connectApp, 2000);
    }
  }
})();

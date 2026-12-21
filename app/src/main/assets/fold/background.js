// Diagnostics + fallback. Runs once in the extension's background page.
// It tells the app what permissions the extension really has, and also registers the fold scripts
// a second way (dynamically) in case the manifest-declared content scripts are not being injected.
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
  try {
    const port = browser.runtime.connectNative("webwrapperBg");
    port.postMessage(info);
    // Content scripts report here (they can't always reach the app themselves); pass it on.
    browser.runtime.onMessage.addListener((msg, sender) => {
      try { port.postMessage({ content: msg }); } catch (e) {}
    });
  } catch (e) { /* nothing more we can do */ }
})();

// Extension background page. It is the go-between for the Android app and the web pages:
//  - fold state (from the app)   -> every page's fold-bridge.js (port name "fold")
//  - video commands (from the app) -> every frame's video-control.js (port name "video")
let latest = null;
let appPort = null;
const foldPorts = new Set();
const videoPorts = new Set();

browser.runtime.onConnect.addListener((p) => {
  const set = p.name === "video" ? videoPorts : foldPorts;
  set.add(p);
  p.onDisconnect.addListener(() => set.delete(p));
  if (set === foldPorts && latest) { try { p.postMessage(latest); } catch (e) {} }
});

// The line to the app. It can drop, so reconnect when it does.
function connectApp() {
  try {
    const port = browser.runtime.connectNative("webwrapperBg");
    appPort = port;
    port.onMessage.addListener((message) => {
      const targets = message && message.cmd ? videoPorts : foldPorts;
      if (!(message && message.cmd)) latest = message;
      for (const p of targets) { try { p.postMessage(message); } catch (e) {} }
    });
    port.onDisconnect.addListener(() => { appPort = null; setTimeout(connectApp, 1000); });
  } catch (e) {
    setTimeout(connectApp, 2000);
  }
}
connectApp();

// Also register the in-page script at runtime, as a second route in case the manifest one is skipped.
// (fold-page.js only ever runs once per page, so doing both is harmless.)
(async () => {
  for (const world of ["MAIN", undefined]) {
    try {
      const opts = { matches: ["<all_urls>"], js: [{ file: "fold-page.js" }], runAt: "document_start" };
      if (world) opts.world = world;
      await browser.contentScripts.register(opts);
      return;
    } catch (e) { /* try the next option */ }
  }
})();

// Runs in the extension's own (isolated) world in every page's top frame.
// Its only job: receive the fold state from the Android app and hand it to fold-page.js, which runs
// in the page's own world (a script there can't talk to the app directly).
(function () {
  "use strict";
  const STATE_EVENT = "webwrapper-fold";           // bridge -> page: detail is the state as a JSON string
  const REQUEST_EVENT = "webwrapper-fold-request"; // page -> bridge: "send me the latest state again"
  const APP_NAME = "webwrapperFold";               // must match FoldBridge.APP_NAME in the Android code

  // Diagnostics: tell the background page (which tells the app) what this script is doing.
  const note = (what) => {
    let page = "?";
    try { page = window.wrappedJSObject.__webwrapperFold === true ? "page-script yes" : "page-script NO"; } catch (e) { page = "page-script error " + e; }
    try { browser.runtime.sendMessage({ what, page, url: location.href }); } catch (e) {}
  };
  note("bridge started");

  let latest = null;
  let attempts = 0;

  const publish = (json) => {
    latest = json;
    window.dispatchEvent(new CustomEvent(STATE_EVENT, { detail: json }));
  };

  window.addEventListener(REQUEST_EVENT, () => {
    if (latest) publish(latest);
  });

  // The app may not be listening yet when a page starts (for example right after launch), so keep
  // retrying for a few seconds instead of giving up on the first failed connection.
  const retry = () => {
    if (attempts++ < 20) setTimeout(connect, 250 * Math.min(attempts, 8));
  };

  function connect() {
    let port;
    try {
      port = browser.runtime.connectNative(APP_NAME);
    } catch (e) {
      note("connectNative threw: " + e);
      retry();
      return;
    }
    // Diagnostics: tell the app whether the in-page script (fold-page.js, MAIN world) is running.
    const report = () => {
      let ran = "unknown";
      try { ran = window.wrappedJSObject.__webwrapperFold === true ? "yes" : "NO"; } catch (e) { ran = "error " + e; }
      try { port.postMessage({ pageScriptRan: ran, url: location.href }); } catch (e) {}
    };
    report();
    setTimeout(report, 500);
    port.onMessage.addListener((message) => {
      attempts = 0;
      publish(JSON.stringify(message));
    });
    port.onDisconnect.addListener(() => {
      note("native port disconnected: " + (browser.runtime.lastError && browser.runtime.lastError.message));
      retry();
    });
    note("connectNative returned a port");
  }

  connect();
})();

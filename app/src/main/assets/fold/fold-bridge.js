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
  setTimeout(() => note("still running"), 3000);

  let latest = null;
  let attempts = 0;

  const publish = (json) => {
    latest = json;
    window.dispatchEvent(new CustomEvent(STATE_EVENT, { detail: json }));
    // Diagnostics: the page script sets data-device-posture on <html> when it receives the state.
    setTimeout(() => {
      const attr = document.documentElement && document.documentElement.getAttribute("data-device-posture");
      note("got " + json.slice(0, 40) + " -> page <html> data-device-posture=" + attr);
    }, 300);
  };

  window.addEventListener(REQUEST_EVENT, () => {
    if (latest) publish(latest);
  });

  // The app may not be listening yet when a page starts (for example right after launch), so keep
  // retrying for a few seconds instead of giving up on the first failed connection.
  const retry = () => {
    if (attempts++ < 20) setTimeout(connect, 250 * Math.min(attempts, 8));
  };

  // Talk to this extension's background page (which holds the line to the app).
  function connect() {
    let port;
    try {
      port = browser.runtime.connect({ name: "fold" });
    } catch (e) {
      note("runtime.connect threw: " + e);
      retry();
      return;
    }
    port.onMessage.addListener((message) => {
      attempts = 0;
      publish(JSON.stringify(message));
    });
    port.onDisconnect.addListener(() => {
      note("background port disconnected");
      retry();
    });
    note("connected to background");
  }

  connect();
})();

// Runs in the extension's own (isolated) world in every page's top frame.
// Its only job: receive the fold state from the Android app and hand it to fold-page.js, which runs
// in the page's own world (a script there can't talk to the app directly).
(function () {
  "use strict";
  const STATE_EVENT = "webwrapper-fold";           // bridge -> page: detail is the state as a JSON string
  const REQUEST_EVENT = "webwrapper-fold-request"; // page -> bridge: "send me the latest state again"
  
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

  // Talk to the extension's background page (which holds the line to the app).
  function connect() {
    let port;
    try {
      port = browser.runtime.connect({ name: "fold" });
    } catch (e) {
      retry();
      return;
    }
    port.onMessage.addListener((message) => {
      attempts = 0;
      publish(JSON.stringify(message));
    });
    port.onDisconnect.addListener(() => {
      retry();
    });
  }

  connect();
})();

// Runs in every frame. Lets the app's on-screen buttons (shown below the video in tabletop mode)
// play/pause and seek the video on the page.
(function () {
  "use strict";

  // The video to control: the one that is fullscreen, otherwise the biggest one on the page.
  function findVideo() {
    const full = document.fullscreenElement;
    if (full) {
      if (full.tagName === "VIDEO") return full;
      const inside = full.querySelector("video");
      if (inside) return inside;
    }
    let best = null, area = 0;
    for (const v of document.querySelectorAll("video")) {
      const r = v.getBoundingClientRect();
      if (r.width * r.height > area) { best = v; area = r.width * r.height; }
    }
    return area > 100 * 100 ? best : null;
  }

  function run(command) {
    const video = findVideo();
    if (!video) return;
    if (command === "toggle") {
      if (video.paused) video.play(); else video.pause();
    } else if (command.startsWith("seek:")) {
      video.currentTime = Math.max(0, video.currentTime + Number(command.slice(5)));
    }
  }

  let attempts = 0;
  function connect() {
    let port;
    try { port = browser.runtime.connect({ name: "video" }); }
    catch (e) { if (attempts++ < 10) setTimeout(connect, 500); return; }
    port.onMessage.addListener((message) => { if (message && message.cmd) run(message.cmd); });
    port.onDisconnect.addListener(() => { if (attempts++ < 10) setTimeout(connect, 500); });
  }
  connect();
})();

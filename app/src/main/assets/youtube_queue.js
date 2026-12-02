
// AdShield playlists: tell the app when a video ends so it can play the next one in your playlist.
(function () {
  if (window.__adshieldQueueInit) return;
  window.__adshieldQueueInit = true;
  window.__adshieldQueue = /[?&]adshield=1/.test(location.search);
  if (!window.__adshieldQueue) return;
  function adOnScreen() { return !!document.querySelector('.ad-showing, .ad-interrupting'); }

  document.addEventListener('ended', function (e) {
    if (!e.target || e.target.tagName !== 'VIDEO' || adOnScreen()) return;
    if (window.adshieldBridge) window.adshieldBridge.postMessage('ended');
  }, true);

  // Start playing as soon as the video is ready (no tap needed in a playlist).
  var tries = 0;
  var t = setInterval(function () {
    var v = document.querySelector('video');
    if (++tries > 40) { clearInterval(t); return; }
    if (!v || adOnScreen()) return;
    if (!v.paused) { clearInterval(t); return; }
    if (v.readyState >= 2 && !v.ended) v.play().catch(function () {});
  }, 500);
})();

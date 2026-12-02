
// AdShield: always continue with the next video when one ends (also with the screen off).
(function () {
  if (window.__adshieldAutoNext) return;
  window.__adshieldAutoNext = true;
  function adOnScreen() { return !!document.querySelector('.ad-showing, .ad-interrupting'); }
  function currentId() { var m = location.href.match(/[?&]v=([^&#]+)/); return m ? m[1] : ''; }

  function playNext() {
    var btn = document.querySelector(
      '.ytp-next-button, button[aria-label^="Next video"], button[aria-label="Next"], ' +
      '.player-controls-middle-core-buttons button:last-child');
    if (btn && btn.offsetParent !== null) { btn.click(); return; }
    var me = currentId();
    var links = document.querySelectorAll('a[href*="/watch?v="]');
    for (var i = 0; i < links.length; i++) {
      var href = links[i].getAttribute('href') || '';
      if (me && href.indexOf(me) >= 0) continue;
      if (links[i].closest('ad-slot-renderer, ytm-ad-slot-renderer, ytd-ad-slot-renderer')) continue;
      links[i].click();
      return;
    }
  }

  // When a real video (not an ad) ends: if YouTube has not moved on by itself in 4 s, do it.
  window.__adshieldPlayNext = playNext;

  document.addEventListener('ended', function (e) {
    if (!e.target || e.target.tagName !== 'VIDEO' || adOnScreen()) return;
    if (window.__adshieldQueue) return; // playing one of your playlists: the app picks the next video
    if (location.hostname === 'music.youtube.com') return;
    var endedOn = location.href;
    setTimeout(function () {
      if (location.href === endedOn && !adOnScreen()) playNext();
    }, 4000);
  }, true);

  // After moving to the next video, make sure it actually starts playing.
  var lastHref = location.href;
  setInterval(function () {
    if (location.href === lastHref) return;
    lastHref = location.href;
    var tries = 0;
    var t = setInterval(function () {
      var v = document.querySelector('video');
      if (++tries > 20) { clearInterval(t); return; }
      if (v && v.paused && v.readyState >= 2 && !v.ended) { v.play().catch(function () {}); clearInterval(t); }
      else if (v && !v.paused) clearInterval(t);
    }, 500);
  }, 700);
})();

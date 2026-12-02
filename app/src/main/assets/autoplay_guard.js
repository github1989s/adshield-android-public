// AdShield: videos only play when YOU tap them, on every website.
// Stops feed videos playing by themselves (Facebook, Instagram, news sites) and
// "next video" autoplay (YouTube, Hotstar and others).
(function () {
  if (window.__adshieldAutoplayGuard) return;
  window.__adshieldAutoplayGuard = true;
  if (location.hostname === 'music.youtube.com') return; // music: next song should play

  var lastTap = 0;      // last real tap (a scroll is not a tap)
  var lastAdSeen = 0;   // YouTube: content resumes by itself after an ad
  var approved = new WeakMap(); // video element -> source you started

  ['click', 'keydown', 'pointerup'].forEach(function (t) {
    window.addEventListener(t, function (e) {
      if (e.isTrusted) lastTap = Date.now();
    }, true);
  });

  setInterval(function () {
    if (document.querySelector('.ad-showing, .ad-interrupting')) lastAdSeen = Date.now();
  }, 300);

  function check(e) {
    var v = e.target;
    if (!v || v.tagName !== 'VIDEO') return;
    var src = v.currentSrc || v.src || '';
    var now = Date.now();
    // Playing one of your AdShield playlists: always allowed
    if (window.__adshieldQueue) { approved.set(v, src); return; }
    // Same video you already started (resume after buffering, seeking, etc.)
    if (approved.get(v) === src) return;
    // You tapped just now, or it is the video continuing after an ad
    if (now - lastTap < 3000 || now - lastAdSeen < 8000 || now - (window.__adshieldCmd || 0) < 3000) {
      approved.set(v, src);
      return;
    }
    // Nobody tapped: stop it
    v.pause();
  }

  document.addEventListener('play', check, true);
  document.addEventListener('playing', check, true);
})();

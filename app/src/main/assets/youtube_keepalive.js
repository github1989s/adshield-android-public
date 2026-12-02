
// AdShield: keep YouTube playing until you close the app.
// YouTube pauses with "Video paused. Continue watching?" when nobody touches the screen
// for a while. We tell YouTube you are still here, and answer "Yes" if the popup appears.
(function () {
  if (window.__adshieldKeepAlive) return;
  window.__adshieldKeepAlive = true;

  function stillHere() { try { window._lact = Date.now(); } catch (e) {} }
  stillHere();
  setInterval(stillHere, 30000);

  var WORDS = ['continue watching', 'still watching', 'video paused', 'are you still there'];
  function isStillWatchingPopup(el) {
    var t = (el.innerText || el.textContent || '').toLowerCase();
    for (var i = 0; i < WORDS.length; i++) if (t.indexOf(WORDS[i]) >= 0) return true;
    return false;
  }

  setInterval(function () {
    var popups = document.querySelectorAll(
      'yt-confirm-dialog-renderer, ytm-confirm-dialog-renderer, tp-yt-paper-dialog, ' +
      'ytm-dialog, .dialog, [role="dialog"], [role="alertdialog"], ytm-mealbar-promo-renderer');
    for (var i = 0; i < popups.length; i++) {
      var p = popups[i];
      if (!p.getClientRects().length || !isStillWatchingPopup(p)) continue;
      var buttons = p.querySelectorAll('button, [role="button"], yt-button-renderer, tp-yt-paper-button');
      for (var j = 0; j < buttons.length; j++) {
        var label = ((buttons[j].innerText || '') + ' ' + (buttons[j].getAttribute('aria-label') || ''))
          .trim().toLowerCase();
        if (label.indexOf('yes') === 0 || label.indexOf('continue') >= 0 || label.indexOf('keep') >= 0) {
          buttons[j].click();
          break;
        }
      }
      var v = document.querySelector('video');
      if (v && v.paused && !v.ended) v.play().catch(function () {});
      stillHere();
    }
  }, 2000);

  // Tell AdShield when the video plays or pauses (for the lock screen ⏯ button).
  function send(m) { if (window.adshieldBridge) window.adshieldBridge.postMessage(m); }
  document.addEventListener('playing', function (e) {
    if (e.target && e.target.tagName === 'VIDEO') send('playing');
  }, true);
  document.addEventListener('pause', function (e) {
    if (e.target && e.target.tagName === 'VIDEO' && !e.target.ended) send('paused');
  }, true);
})();

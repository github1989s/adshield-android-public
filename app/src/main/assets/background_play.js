// AdShield: keep videos playing when the screen is off or you switch apps.
// Websites pause videos when they think the page is hidden, so we always report "visible".
(function () {
  if (window.__adshieldBG) return;
  window.__adshieldBG = true;
  function always(prop, value) {
    try {
      Object.defineProperty(Document.prototype, prop, { configurable: true, get: function () { return value; } });
    } catch (e) {}
  }
  always('hidden', false);
  always('webkitHidden', false);
  always('visibilityState', 'visible');
  always('webkitVisibilityState', 'visible');
  try { Document.prototype.hasFocus = function () { return true; }; } catch (e) {}
  var stop = function (e) { e.stopImmediatePropagation(); };
  ['visibilitychange', 'webkitvisibilitychange'].forEach(function (t) {
    window.addEventListener(t, stop, true);
    document.addEventListener(t, stop, true);
  });
  window.addEventListener('blur', stop, true);
  window.addEventListener('pagehide', stop, true);
  window.addEventListener('freeze', stop, true);
})();

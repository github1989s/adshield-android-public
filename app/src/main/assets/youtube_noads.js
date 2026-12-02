// AdShield: removes ads on YouTube's website. Runs before YouTube's own scripts.
(function () {
  if (window.__adshieldYT) return;
  window.__adshieldYT = true;

  // 1. Remove the ad instructions from YouTube's video data so ads are never scheduled.
  var AD_KEYS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams'];
  function prune(o, depth) {
    if (!o || typeof o !== 'object' || (depth = depth || 0) > 4) return o;
    try {
      for (var i = 0; i < AD_KEYS.length; i++) {
        if (Object.prototype.hasOwnProperty.call(o, AD_KEYS[i])) delete o[AD_KEYS[i]];
      }
      if (o.playerResponse) prune(o.playerResponse, depth + 1);
      if (Array.isArray(o)) for (var j = 0; j < o.length && j < 10; j++) prune(o[j], depth + 1);
      else if (o.response) prune(o.response, depth + 1);
    } catch (e) {}
    return o;
  }

  var origParse = JSON.parse;
  JSON.parse = function () {
    return prune(origParse.apply(this, arguments));
  };

  if (window.Response && Response.prototype.json) {
    var origJson = Response.prototype.json;
    Response.prototype.json = function () {
      return origJson.apply(this, arguments).then(function (r) { return prune(r); });
    };
  }

  ['ytInitialPlayerResponse', 'playerResponse'].forEach(function (name) {
    var value;
    try {
      Object.defineProperty(window, name, {
        configurable: true,
        get: function () { return value; },
        set: function (v) { value = prune(v); }
      });
    } catch (e) {}
  });

  // 2. Hide ad boxes in the feed, search results and under videos.
  var css = [
    'ytm-promoted-sparkles-web-renderer', 'ytm-promoted-sparkles-text-search-renderer',
    'ytm-promoted-video-renderer', 'ytm-companion-ad-renderer', 'ytm-companion-slot',
    'ytm-ad-slot-renderer', 'ad-slot-renderer', 'ytm-in-feed-ad-layout-renderer',
    'ytm-mealbar-promo-renderer', 'ytm-statement-banner-renderer',
    'ytm-rich-item-renderer:has(ad-slot-renderer)', 'ytm-rich-item-renderer:has(ytm-ad-slot-renderer)',
    'ytd-ad-slot-renderer', 'ytd-promoted-video-renderer', 'ytd-display-ad-renderer',
    'ytd-banner-promo-renderer', 'ytd-in-feed-ad-layout-renderer', 'ytd-player-legacy-desktop-watch-ads-renderer',
    'ytd-rich-item-renderer:has(ytd-ad-slot-renderer)', '#player-ads', '#masthead-ad',
    '.ytp-ad-overlay-container', '.ytp-ad-overlay-slot', '.ytp-ad-image-overlay',
    'ytm-paid-content-overlay-renderer', '.ytm-paid-content-overlay'
  ].join(',') + '{display:none !important}';

  function addStyle() {
    var root = document.head || document.documentElement;
    if (!root) return false;
    var s = document.createElement('style');
    s.textContent = css;
    root.appendChild(s);
    return true;
  }
  if (!addStyle()) document.addEventListener('DOMContentLoaded', addStyle);

  // 3. Safety net: if an ad still starts, mute it, jump to its end and press "Skip".
  var inAd = false;
  setInterval(function () {
    var player = document.querySelector('.ad-showing, .ad-interrupting');
    var video = document.querySelector('video');
    if (player && video) {
      inAd = true;
      video.muted = true;
      if (isFinite(video.duration) && video.duration > 0) video.currentTime = video.duration;
      try { video.playbackRate = 16; } catch (e) {}
    } else if (inAd && video) {
      inAd = false;
      video.muted = false;
      video.playbackRate = 1;
    }
    var skip = document.querySelector(
      '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, ' +
      'button.ytp-ad-skip-button-container, .ytm-skip-ad-button, [class*="skip-ad"] button');
    if (skip) skip.click();
  }, 250);
})();

// AdShield: stop YouTube from automatically playing the next video.
(function () {
  if (window.__adshieldNoAutoplay) return;
  window.__adshieldNoAutoplay = true;
  var lastTouch = 0, endedAt = 0, toggledFor = '';
  ['touchstart', 'mousedown', 'keydown'].forEach(function (t) {
    window.addEventListener(t, function () { lastTouch = Date.now(); }, true);
  });
  function adOnScreen() { return !!document.querySelector('.ad-showing, .ad-interrupting'); }

  // A real video ended (not an ad): remember when.
  document.addEventListener('ended', function (e) {
    if (e.target && e.target.tagName === 'VIDEO' && !adOnScreen()) endedAt = Date.now();
  }, true);

  // If another video starts right after, and you did not tap anything, pause it.
  document.addEventListener('playing', function (e) {
    var v = e.target;
    if (!v || v.tagName !== 'VIDEO' || adOnScreen()) return;
    if (endedAt && Date.now() - endedAt < 20000 && Date.now() - lastTouch > 4000) {
      v.pause();
    }
    endedAt = 0;
  }, true);

  // Also switch YouTube's own "Autoplay" toggle off (once per page).
  setInterval(function () {
    if (toggledFor === location.href) return;
    var t = document.querySelector(
      '.ytm-autonav-toggle-button-container[aria-pressed="true"], ' +
      'button[aria-label*="utoplay is on"], .ytp-autonav-toggle-button[aria-checked="true"]');
    if (t) { t.click(); toggledFor = location.href; }
  }, 1500);
})();

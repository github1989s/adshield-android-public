package com.adshield.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;

/** A built-in browser that blocks ads: ad servers are cut off and YouTube video ads are removed. */
public class BrowserActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_CLOSE = "close";
    public static final String EXTRA_QUEUE_IDS = "queue_ids";
    public static final String EXTRA_QUEUE_TITLES = "queue_titles";
    public static final String EXTRA_QUEUE_NAME = "queue_name";
    public static final String EXTRA_QUEUE_START = "queue_start";

    // Playlist being played (null when none)
    private java.util.ArrayList<String> queueIds;
    private java.util.ArrayList<String> queueTitles;
    private String queueName;
    private int queuePos;
    private View queueBar;
    private TextView queueText;
    private View addButton;
    private static final String HOME = "file:///android_asset/home.html";

    /** YouTube addresses that only serve ads or ad tracking (safe to block). */
    private static final String[] AD_PATHS = {
            "/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info", "/pcs/activeview"
    };

    private WebView web;
    private EditText address;
    private ProgressBar progress;
    private TextView counter;
    private FrameLayout fullscreen;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private String youtubeScript = "";
    private String backgroundScript = "";
    private String autoplayScript = "";
    private String queueScript = "";
    private boolean docStartScriptInstalled;
    private final AtomicLong blockedHere = new AtomicLong();
    private static java.lang.ref.WeakReference<BrowserActivity> current;

    /** Lock screen / notification buttons: play, pause, next, prev. */
    static void mediaCommand(String cmd) {
        BrowserActivity a = current != null ? current.get() : null;
        if (a == null) return;
        a.runOnUiThread(() -> a.handleMediaCommand(cmd));
    }

    private void handleMediaCommand(String cmd) {
        String mark = "window.__adshieldCmd=Date.now();var v=document.querySelector('video');";
        switch (cmd) {
            case "play":
                web.evaluateJavascript(mark + "if(v){v.play();}", null);
                BackgroundPlayService.nowPlaying(null, null, true, null);
                break;
            case "pause":
                web.evaluateJavascript(mark + "if(v){v.pause();}", null);
                BackgroundPlayService.nowPlaying(null, null, false, null);
                break;
            case "next":
                if (queueIds != null && queuePos < queueIds.size() - 1) {
                    playQueueItem(queuePos + 1);
                } else if (queueIds == null) {
                    web.evaluateJavascript(mark + "if(window.__adshieldPlayNext){window.__adshieldPlayNext();}"
                            + "else{var b=document.querySelector('.ytp-next-button');if(b)b.click();}", null);
                }
                break;
            case "prev":
                if (queueIds != null && queuePos > 0) {
                    playQueueItem(queuePos - 1);
                } else if (queueIds == null && web.canGoBack()) {
                    web.goBack();
                } else {
                    web.evaluateJavascript(mark + "if(v){v.currentTime=0;v.play();}", null);
                }
                break;
            default:
                break;
        }
    }

    /** Called when AdShield is swiped away from Recent apps: stop all playback. */
    static void closeFromService() {
        BrowserActivity a = current != null ? current.get() : null;
        if (a == null) return;
        a.runOnUiThread(() -> {
            try {
                a.web.loadUrl("about:blank");
            } catch (Exception ignored) {
            }
            a.finish();
        });
    }
    private final Chrome chrome = new Chrome();

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browser);

        web = findViewById(R.id.web);
        address = findViewById(R.id.address);
        progress = findViewById(R.id.progress);
        counter = findViewById(R.id.counter);
        fullscreen = findViewById(R.id.fullscreen);

        youtubeScript = readAsset("youtube_noads.js");
        backgroundScript = readAsset("background_play.js");
        queueScript = readAsset("youtube_queue.js") + readAsset("youtube_keepalive.js");
        if (Prefs.blockAutoplay(this)) {
            autoplayScript = readAsset("autoplay_guard.js");
        } else {
            // Autoplay allowed: drop the YouTube-only "no next video" part as well.
            int cut = youtubeScript.indexOf("// AdShield: stop YouTube from automatically playing");
            if (cut > 0) youtubeScript = youtubeScript.substring(0, cut);
            youtubeScript = youtubeScript + readAsset("youtube_autonext.js");
        }
        if (Blocklist.size() == 0) Blocklist.load(getApplicationContext());

        // Keep the page running at full speed even when it is not on screen.
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        current = new java.lang.ref.WeakReference<>(this);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(false);
        // Look like the normal Chrome browser so sites (and Google sign-in) treat us as one.
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replace(" Version/4.0", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        // Run the YouTube script before YouTube's own scripts (supported by almost all phones).
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            Set<String> origins = new HashSet<>();
            Collections.addAll(origins, "https://m.youtube.com", "https://www.youtube.com",
                    "https://youtube.com", "https://music.youtube.com");
            WebViewCompat.addDocumentStartJavaScript(web, youtubeScript + queueScript, origins);
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                // Only YouTube pages can send AdShield the single message "a video ended".
                WebViewCompat.addWebMessageListener(web, "adshieldBridge", origins,
                        (view, message, sourceOrigin, isMainFrame, reply) -> {
                            if (!isMainFrame) return;
                            String m = message.getData();
                            if ("ended".equals(m)) onVideoEnded();
                            else if ("playing".equals(m)) BackgroundPlayService.nowPlaying(null, null, true, null);
                            else if ("paused".equals(m)) BackgroundPlayService.nowPlaying(null, null, false, null);
                        });
            }
            // Keep videos playing with the screen off, on every website.
            WebViewCompat.addDocumentStartJavaScript(web, backgroundScript, Collections.singleton("*"));
            if (!autoplayScript.isEmpty()) {
                WebViewCompat.addDocumentStartJavaScript(web, autoplayScript, Collections.singleton("*"));
            }
            docStartScriptInstalled = true;
        }

        web.setWebViewClient(new Client());
        web.setWebChromeClient(chrome);

        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                go(address.getText().toString());
                return true;
            }
            return false;
        });
        findViewById(R.id.btn_home).setOnClickListener(v -> web.loadUrl(HOME));
        findViewById(R.id.btn_reload).setOnClickListener(v -> web.reload());
        queueBar = findViewById(R.id.queue_bar);
        queueText = findViewById(R.id.q_text);
        addButton = findViewById(R.id.btn_add_pl);
        addButton.setOnClickListener(v -> addCurrentToPlaylist());
        findViewById(R.id.q_prev).setOnClickListener(v -> {
            if (queueIds != null && queuePos > 0) playQueueItem(queuePos - 1);
        });
        findViewById(R.id.q_next).setOnClickListener(v -> {
            if (queueIds != null && queuePos < queueIds.size() - 1) playQueueItem(queuePos + 1);
        });

        // Keeps videos playing while the screen is off; stops when the browser is closed.
        BackgroundPlayService.start(this);

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else if (!startQueue(getIntent())) {
            String start = urlFromIntent(getIntent());
            web.loadUrl(start != null ? start : HOME);
        }
    }

    // ------------------------------------------------------------------ playlists

    /** Starts playing a playlist if the intent carries one. */
    private boolean startQueue(Intent i) {
        java.util.ArrayList<String> ids = i.getStringArrayListExtra(EXTRA_QUEUE_IDS);
        if (ids == null || ids.isEmpty()) return false;
        queueIds = ids;
        queueTitles = i.getStringArrayListExtra(EXTRA_QUEUE_TITLES);
        queueName = i.getStringExtra(EXTRA_QUEUE_NAME);
        playQueueItem(Math.max(0, Math.min(ids.size() - 1, i.getIntExtra(EXTRA_QUEUE_START, 0))));
        return true;
    }

    private void playQueueItem(int pos) {
        queuePos = pos;
        queueText.setText(getString(R.string.queue_status, queueName == null ? "" : queueName,
                pos + 1, queueIds.size()));
        queueBar.setVisibility(View.VISIBLE);
        web.loadUrl(PlaylistStore.watchUrl(queueIds.get(pos)));
    }

    private void stopQueue() {
        queueIds = null;
        queueTitles = null;
        queueBar.setVisibility(View.GONE);
    }

    /** A YouTube video finished: continue with your playlist (or YouTube's next video). */
    private void onVideoEnded() {
        if (queueIds != null) {
            String now = PlaylistStore.videoId(web.getUrl());
            if (queueIds.get(queuePos).equals(now)) {
                if (queuePos < queueIds.size() - 1) {
                    playQueueItem(queuePos + 1);
                } else {
                    stopQueue();
                    Toast.makeText(this, R.string.pl_finished, Toast.LENGTH_SHORT).show();
                }
                return;
            }
            stopQueue(); // you moved to another video yourself
        }
        if (!Prefs.blockAutoplay(this)) {
            web.evaluateJavascript("window.__adshieldPlayNext && window.__adshieldPlayNext()", null);
        }
    }

    /** ＋ button: save the YouTube video on screen into one of your playlists. */
    private void addCurrentToPlaylist() {
        String id = PlaylistStore.videoId(web.getUrl());
        if (id == null) {
            Toast.makeText(this, R.string.pl_open_video_first, Toast.LENGTH_LONG).show();
            return;
        }
        String t = web.getTitle() == null ? "" : web.getTitle().replaceAll("\\s*-\\s*YouTube\\s*$", "").trim();
        if (t.isEmpty() || t.equalsIgnoreCase("YouTube")) t = getString(R.string.pl_default_title);
        String title = t;

        java.util.List<PlaylistStore.Playlist> lists = PlaylistStore.load(this);
        CharSequence[] items = new CharSequence[lists.size() + 1];
        for (int k = 0; k < lists.size(); k++) {
            PlaylistStore.Playlist p = lists.get(k);
            items[k] = (p.contains(id) ? "✓  " : "📃  ") + p.name;
        }
        items[lists.size()] = getString(R.string.pl_new_item);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.pl_add_to)
                .setItems(items, (d, which) -> {
                    if (which == lists.size()) {
                        PlaylistsActivity.askName(this, getString(R.string.pl_new), "", name -> {
                            PlaylistStore.Playlist p = new PlaylistStore.Playlist(name);
                            p.videos.add(new PlaylistStore.Video(id, title));
                            lists.add(p);
                            PlaylistStore.save(this, lists);
                            Toast.makeText(this, getString(R.string.pl_added, name), Toast.LENGTH_SHORT).show();
                        });
                        return;
                    }
                    PlaylistStore.Playlist p = lists.get(which);
                    if (p.contains(id)) {
                        Toast.makeText(this, R.string.pl_already, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    p.videos.add(new PlaylistStore.Video(id, title));
                    PlaylistStore.save(this, lists);
                    Toast.makeText(this, getString(R.string.pl_added, p.name), Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getBooleanExtra(EXTRA_CLOSE, false)) {
            finish();
            return;
        }
        if (startQueue(intent)) return;
        String u = urlFromIntent(intent);
        if (u != null) {
            stopQueue();
            web.loadUrl(u);
        }
    }

    /** Accepts a direct URL or a link shared from another app (e.g. "Share → AdShield" in YouTube). */
    private String urlFromIntent(Intent i) {
        if (i == null) return null;
        String u = i.getStringExtra(EXTRA_URL);
        if (u == null && Intent.ACTION_SEND.equals(i.getAction())) {
            String text = i.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) {
                Matcher m = Patterns.WEB_URL.matcher(text);
                if (m.find()) u = m.group();
            }
        }
        if (u == null) return null;
        if (!u.startsWith("http")) u = "https://" + u;
        // youtu.be/xyz and youtube.com links open on the mobile site
        return u.replace("://www.youtube.com", "://m.youtube.com")
                .replace("://youtube.com", "://m.youtube.com");
    }

    private void go(String text) {
        text = text.trim();
        if (text.isEmpty()) return;
        String url;
        if (text.startsWith("http://") || text.startsWith("https://")) {
            url = text;
        } else if (!text.contains(" ") && text.contains(".")) {
            url = "https://" + text;
        } else {
            url = "https://www.google.com/search?q=" + encodeQuery(text);
        }
        web.loadUrl(url);
        address.clearFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
    }

    private static String encodeQuery(String q) {
        try {
            return URLEncoder.encode(q, "UTF-8");
        } catch (Exception e) {
            return Uri.encode(q);
        }
    }

    private static boolean isYouTube(String host) {
        return host != null && (host.equals("youtube.com") || host.endsWith(".youtube.com"));
    }

    private boolean shouldBlock(Uri uri) {
        String host = uri.getHost();
        if (host == null) return false;
        if (Blocklist.isBlocked(host)) return true;
        if (isYouTube(host) || host.equals("www.google.com")) {
            String full = uri.toString();
            for (String p : AD_PATHS) if (full.contains(p)) return true;
        }
        return false;
    }

    private void updateCounter() {
        long n = blockedHere.get();
        counter.setText(n > 999 ? "999+" : String.valueOf(n));
    }

    private class Client extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            if (shouldBlock(req.getUrl())) {
                blockedHere.incrementAndGet();
                AdBlockVpnService.blockedCount.incrementAndGet();
                counter.post(BrowserActivity.this::updateCounter);
                return new WebResourceResponse("text/plain", "utf-8",
                        new ByteArrayInputStream(new byte[0]));
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            Uri u = req.getUrl();
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if (scheme.equals("http") || scheme.equals("https")) return false;
            if (scheme.equals("intent")) {
                // Sites try to bounce you into their app; stay in the ad-free browser instead.
                try {
                    Intent i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME);
                    String fallback = i.getStringExtra("browser_fallback_url");
                    if (!TextUtils.isEmpty(fallback)) view.loadUrl(fallback);
                } catch (Exception ignored) {
                }
                return true;
            }
            if (scheme.equals("vnd.youtube")) return true; // "open in app" button: ignore
            // tel:, mailto:, whatsapp:, market: etc. → hand to the right app
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, u));
            } catch (ActivityNotFoundException ignored) {
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            progress.setVisibility(View.VISIBLE);
            showAddress(url);
            injectIfNeeded(view, url);
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            injectIfNeeded(view, url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            progress.setVisibility(View.GONE);
            showAddress(url);
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            // YouTube changes pages without reloading; keep the address bar in sync.
            showAddress(url);
        }
    }

    /** Fallback for very old WebView versions that cannot run scripts at page start. */
    private void injectIfNeeded(WebView view, String url) {
        if (docStartScriptInstalled || url == null) return;
        view.evaluateJavascript(backgroundScript, null);
        if (!autoplayScript.isEmpty()) view.evaluateJavascript(autoplayScript, null);
        if (isYouTube(Uri.parse(url).getHost())) view.evaluateJavascript(youtubeScript + queueScript, null);
    }

    private void showAddress(String url) {
        if (addButton != null) {
            boolean video = url != null && isYouTube(Uri.parse(url).getHost())
                    && PlaylistStore.videoId(url) != null;
            addButton.setVisibility(video ? View.VISIBLE : View.GONE);
        }
        if (url == null || address.hasFocus()) return;
        address.setText(url.startsWith("file:") ? "" : url);
    }

    @SuppressWarnings("deprecation")
    private void setSystemBars(boolean visible) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            if (visible) {
                c.show(WindowInsets.Type.systemBars());
            } else {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(visible ? View.SYSTEM_UI_FLAG_VISIBLE
                    : View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    /** Sends the page / video name to the lock screen. */
    private void reportTitle(String rawTitle) {
        String url = web.getUrl();
        if (url == null || url.startsWith("file:") || url.startsWith("about:")) return;
        String host = Uri.parse(url).getHost();
        boolean yt = isYouTube(host);
        String t = rawTitle == null ? "" : rawTitle.replaceAll("\\s*-\\s*YouTube( Music)?\\s*$", "").trim();
        if (t.isEmpty() || t.equalsIgnoreCase("YouTube")) return;
        String sub = queueIds != null && queueName != null
                ? queueName + "  ·  " + (queuePos + 1) + "/" + queueIds.size()
                : (yt ? "YouTube · AdShield" : (host == null ? "AdShield" : host.replaceFirst("^(www|m)\\.", "")));
        BackgroundPlayService.nowPlaying(t, sub, null, yt ? PlaylistStore.videoId(url) : null);
    }

    private class Chrome extends WebChromeClient {
        @Override
        public void onReceivedTitle(WebView view, String t) {
            reportTitle(t);
        }

        @Override
        public void onProgressChanged(WebView view, int p) {
            progress.setProgress(p);
        }

        // Full-screen video (rotate to landscape works too)
        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }
            customView = view;
            customCallback = callback;
            fullscreen.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            fullscreen.setVisibility(View.VISIBLE);
            setSystemBars(false);
        }

        @Override
        public void onHideCustomView() {
            if (customView == null) return;
            fullscreen.removeView(customView);
            fullscreen.setVisibility(View.GONE);
            customView = null;
            if (customCallback != null) customCallback.onCustomViewHidden();
            customCallback = null;
            setSystemBars(true);
        }
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            chrome.onHideCustomView();
            return;
        }
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        BackgroundPlayService.stop(this);
        try {
            web.loadUrl("about:blank"); // make sure sound stops immediately
        } catch (Exception ignored) {
        }
        web.destroy();
        super.onDestroy();
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            byte[] b = new byte[in.available()];
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r < 0) break;
                off += r;
            }
            return new String(b, 0, off, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}

package com.adshield.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Keeps the ad-free browser alive (and videos playing) while the screen is off, and shows
 * the video's name, picture and ⏮ ⏯ ⏭ controls on the lock screen and in the notification.
 */
public class BackgroundPlayService extends Service {

    private static final String CHANNEL_ID = "adshield_player";
    private static final int NOTIFICATION_ID = 2;
    private static final String ACTION_STOP = "com.adshield.app.STOP_PLAYER";
    private static final String ACTION_TOGGLE = "com.adshield.app.TOGGLE";
    private static final String ACTION_NEXT = "com.adshield.app.NEXT";
    private static final String ACTION_PREV = "com.adshield.app.PREV";
    private static final long WAKE_LIMIT_MS = 12 * 60 * 60 * 1000L; // renewed on every new video

    private static volatile BackgroundPlayService instance;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private MediaSession session;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String title;
    private String subtitle = "AdShield";
    private boolean playing = true;
    private String artVideoId;
    private Bitmap art;
    private boolean foreground;

    public static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, BackgroundPlayService.class));
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, BackgroundPlayService.class));
    }

    /**
     * Updates what the lock screen shows. Pass null for anything that did not change.
     * videoId (YouTube) is used to show the video's thumbnail.
     */
    static void nowPlaying(String newTitle, String newSubtitle, Boolean isPlaying, String videoId) {
        BackgroundPlayService s = instance;
        if (s == null) return;
        s.ui.post(() -> s.update(newTitle, newSubtitle, isPlaying, videoId));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        session = new MediaSession(this, "AdShield");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                BrowserActivity.mediaCommand("play");
            }

            @Override
            public void onPause() {
                BrowserActivity.mediaCommand("pause");
            }

            @Override
            public void onSkipToNext() {
                BrowserActivity.mediaCommand("next");
            }

            @Override
            public void onSkipToPrevious() {
                BrowserActivity.mediaCommand("prev");
            }

            @Override
            public void onStop() {
                BrowserActivity.closeFromService();
                stopSelf();
            }
        });
        session.setSessionActivity(PendingIntent.getActivity(this, 2,
                new Intent(this, BrowserActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE));
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            // "Close" tapped in the notification: close the browser too.
            BrowserActivity.closeFromService();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            BrowserActivity.mediaCommand(playing ? "pause" : "play");
            return START_NOT_STICKY;
        }
        if (ACTION_NEXT.equals(action)) {
            BrowserActivity.mediaCommand("next");
            return START_NOT_STICKY;
        }
        if (ACTION_PREV.equals(action)) {
            BrowserActivity.mediaCommand("prev");
            return START_NOT_STICKY;
        }
        publish();
        holdLocks();
        return START_NOT_STICKY;
    }

    private void holdLocks() {
        if (wakeLock == null) {
            PowerManager pm = getSystemService(PowerManager.class);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AdShield:player");
            wakeLock.setReferenceCounted(false);
        }
        wakeLock.acquire(WAKE_LIMIT_MS); // keeps the phone's processor awake while playing
        if (wifiLock == null) {
            try {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AdShield:player");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            } catch (Exception ignored) {
            }
        }
    }

    private void update(String newTitle, String newSubtitle, Boolean isPlaying, String videoId) {
        boolean changed = false;
        if (newTitle != null && !newTitle.isEmpty() && !newTitle.equals(title)) {
            title = newTitle;
            changed = true;
            holdLocks(); // new video: renew the keep-awake timer
        }
        if (newSubtitle != null && !newSubtitle.equals(subtitle)) {
            subtitle = newSubtitle;
            changed = true;
        }
        if (isPlaying != null && isPlaying != playing) {
            playing = isPlaying;
            changed = true;
        }
        if (videoId != null && !videoId.equals(artVideoId)) {
            artVideoId = videoId;
            art = null;
            changed = true;
            loadThumbnail(videoId);
        } else if (videoId == null && newTitle != null && artVideoId != null) {
            artVideoId = null; // left YouTube: no thumbnail
            art = null;
            changed = true;
        }
        if (changed) publish();
    }

    /** Downloads the YouTube thumbnail for the lock screen picture. */
    private void loadThumbnail(String id) {
        new Thread(() -> {
            Bitmap b = null;
            try {
                HttpURLConnection c = (HttpURLConnection)
                        new URL("https://i.ytimg.com/vi/" + id + "/hqdefault.jpg").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream()) {
                    b = BitmapFactory.decodeStream(in);
                } finally {
                    c.disconnect();
                }
            } catch (Exception ignored) {
            }
            Bitmap result = b;
            ui.post(() -> {
                if (id.equals(artVideoId) && result != null) {
                    art = result;
                    publish();
                }
            });
        }).start();
    }

    /** Pushes the current title/state to the lock screen, notification and Bluetooth devices. */
    private void publish() {
        String shownTitle = title != null ? title : getString(R.string.player_title);

        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, shownTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, shownTitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle);
        if (art != null) md.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
        session.setMetadata(md.build());

        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, playing ? 1f : 0f)
                .build());

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.player_channel), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }

        Notification.Builder nb = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(shownTitle)
                .setContentText(subtitle)
                .setContentIntent(session.getController().getSessionActivity())
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(action(R.drawable.ic_prev, getString(R.string.media_prev), ACTION_PREV, 4))
                .addAction(action(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        getString(playing ? R.string.media_pause : R.string.media_play), ACTION_TOGGLE, 5))
                .addAction(action(R.drawable.ic_next, getString(R.string.media_next), ACTION_NEXT, 6))
                .addAction(action(R.drawable.ic_close, getString(R.string.close), ACTION_STOP, 3))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        if (art != null) nb.setLargeIcon(art);
        Notification n = nb.build();

        if (!foreground) {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
            foreground = true;
        } else {
            nm.notify(NOTIFICATION_ID, n);
        }
    }

    private Notification.Action action(int icon, String label, String act, int requestCode) {
        PendingIntent pi = PendingIntent.getService(this, requestCode,
                new Intent(this, BackgroundPlayService.class).setAction(act), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build();
    }

    /** AdShield swiped away from Recent apps: stop the video and the browser. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        BrowserActivity.closeFromService();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        wakeLock = null;
        wifiLock = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

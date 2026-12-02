package com.adshield.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One playlist: play all, shuffle, tap a video to start there, add by link, reorder, remove. */
public class PlaylistActivity extends Activity {

    static final String EXTRA_INDEX = "index";

    private int index;
    private List<PlaylistStore.Playlist> lists;
    private PlaylistStore.Playlist playlist;
    private BaseAdapter adapter;
    private TextView title, empty;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_playlist);
        index = getIntent().getIntExtra(EXTRA_INDEX, 0);
        title = findViewById(R.id.title);
        empty = findViewById(R.id.empty);
        ListView list = findViewById(R.id.list);

        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return playlist == null ? 0 : playlist.videos.size();
            }

            @Override
            public Object getItem(int i) {
                return playlist.videos.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                return PlaylistsActivity.Rows.make(PlaylistActivity.this, convert,
                        (i + 1) + ".  " + playlist.videos.get(i).title, null);
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((a, v, i, id) -> play(i, false));
        list.setOnItemLongClickListener((a, v, i, id) -> {
            showVideoOptions(i);
            return true;
        });

        findViewById(R.id.btn_play).setOnClickListener(v -> play(0, false));
        findViewById(R.id.btn_shuffle).setOnClickListener(v -> play(0, true));
        findViewById(R.id.btn_add).setOnClickListener(v -> addByLink());
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        lists = PlaylistStore.load(this);
        if (index < 0 || index >= lists.size()) {
            finish();
            return;
        }
        playlist = lists.get(index);
        title.setText(playlist.name);
        empty.setVisibility(playlist.videos.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void play(int start, boolean shuffle) {
        if (playlist.videos.isEmpty()) {
            Toast.makeText(this, R.string.pl_empty_toast, Toast.LENGTH_SHORT).show();
            return;
        }
        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> titles = new ArrayList<>();
        List<PlaylistStore.Video> order = new ArrayList<>(playlist.videos);
        if (shuffle) {
            Collections.shuffle(order);
            start = 0;
        }
        for (PlaylistStore.Video v : order) {
            ids.add(v.id);
            titles.add(v.title);
        }
        startActivity(new Intent(this, BrowserActivity.class)
                .putStringArrayListExtra(BrowserActivity.EXTRA_QUEUE_IDS, ids)
                .putStringArrayListExtra(BrowserActivity.EXTRA_QUEUE_TITLES, titles)
                .putExtra(BrowserActivity.EXTRA_QUEUE_NAME, playlist.name)
                .putExtra(BrowserActivity.EXTRA_QUEUE_START, start));
    }

    private void showVideoOptions(int i) {
        PlaylistStore.Video v = playlist.videos.get(i);
        new AlertDialog.Builder(this)
                .setTitle(v.title)
                .setItems(new CharSequence[]{
                        getString(R.string.pl_move_up), getString(R.string.pl_move_down),
                        getString(R.string.pl_remove)}, (d, which) -> {
                    if (which == 0 && i > 0) {
                        Collections.swap(playlist.videos, i, i - 1);
                    } else if (which == 1 && i < playlist.videos.size() - 1) {
                        Collections.swap(playlist.videos, i, i + 1);
                    } else if (which == 2) {
                        playlist.videos.remove(i);
                    } else {
                        return;
                    }
                    PlaylistStore.save(this, lists);
                    reload();
                })
                .show();
    }

    /** Paste a YouTube link (from the YouTube app's Share → Copy link). */
    private void addByLink() {
        EditText input = new EditText(this);
        input.setHint(R.string.pl_link_hint);
        input.setSingleLine(true);
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                String text = clip.getItemAt(0).getText().toString();
                if (PlaylistStore.videoId(text) != null) input.setText(text);
            }
        }
        FrameLayout box = new FrameLayout(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle(R.string.pl_add_link)
                .setView(box)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    String id = PlaylistStore.videoId(input.getText().toString());
                    if (id == null) {
                        Toast.makeText(this, R.string.pl_bad_link, Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (playlist.contains(id)) {
                        Toast.makeText(this, R.string.pl_already, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    fetchTitleAndAdd(id);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Gets the video's name from YouTube so the list is readable. */
    private void fetchTitleAndAdd(String id) {
        String playlistName = playlist.name;
        new Thread(() -> {
            String t = getString(R.string.pl_default_title);
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=" + id)
                        .openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream()) {
                    byte[] b = new byte[16384];
                    int n, off = 0;
                    while ((n = in.read(b, off, b.length - off)) > 0 && off < b.length) off += n;
                    t = new JSONObject(new String(b, 0, off, StandardCharsets.UTF_8)).optString("title", t);
                } finally {
                    c.disconnect();
                }
            } catch (Exception ignored) {
            }
            String finalTitle = t;
            ui.post(() -> {
                List<PlaylistStore.Playlist> fresh = PlaylistStore.load(this);
                if (index < fresh.size() && fresh.get(index).name.equals(playlistName)
                        && !fresh.get(index).contains(id)) {
                    fresh.get(index).videos.add(new PlaylistStore.Video(id, finalTitle));
                    PlaylistStore.save(this, fresh);
                    Toast.makeText(this, getString(R.string.pl_added, playlistName), Toast.LENGTH_SHORT).show();
                }
                reload();
            });
        }).start();
    }
}

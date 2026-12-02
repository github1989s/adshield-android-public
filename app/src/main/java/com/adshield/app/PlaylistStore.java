package com.adshield.app;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Saves your playlists in a small file on the phone (nothing is sent anywhere). */
final class PlaylistStore {

    static final class Video {
        String id;
        String title;

        Video(String id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    static final class Playlist {
        String name;
        final List<Video> videos = new ArrayList<>();

        Playlist(String name) {
            this.name = name;
        }

        boolean contains(String id) {
            for (Video v : videos) if (v.id.equals(id)) return true;
            return false;
        }
    }

    private static final String FILE = "playlists.json";
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");

    private PlaylistStore() {}

    static synchronized List<Playlist> load(Context c) {
        List<Playlist> out = new ArrayList<>();
        File f = new File(c.getFilesDir(), FILE);
        if (!f.exists()) return out;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r < 0) break;
                off += r;
            }
            JSONArray arr = new JSONArray(new String(b, 0, off, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Playlist p = new Playlist(o.optString("name", "Playlist"));
                JSONArray vids = o.optJSONArray("videos");
                if (vids != null) {
                    for (int j = 0; j < vids.length(); j++) {
                        JSONObject v = vids.getJSONObject(j);
                        p.videos.add(new Video(v.getString("id"), v.optString("title", "YouTube video")));
                    }
                }
                out.add(p);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static synchronized void save(Context c, List<Playlist> lists) {
        try {
            JSONArray arr = new JSONArray();
            for (Playlist p : lists) {
                JSONObject o = new JSONObject();
                o.put("name", p.name);
                JSONArray vids = new JSONArray();
                for (Video v : p.videos) {
                    JSONObject vo = new JSONObject();
                    vo.put("id", v.id);
                    vo.put("title", v.title);
                    vids.put(vo);
                }
                o.put("videos", vids);
                arr.put(o);
            }
            File tmp = new File(c.getFilesDir(), FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(new File(c.getFilesDir(), FILE));
        } catch (Exception ignored) {
        }
    }

    /** Finds the 11-character video ID in any YouTube link (watch, youtu.be, shorts, live). */
    static String videoId(String url) {
        if (url == null) return null;
        url = url.trim();
        if (ID.matcher(url).matches()) return url;
        try {
            Uri u = Uri.parse(url.startsWith("http") ? url : "https://" + url);
            String host = u.getHost() == null ? "" : u.getHost();
            String v = u.getQueryParameter("v");
            if (v != null && ID.matcher(v).matches()) return v;
            List<String> seg = u.getPathSegments();
            if (host.endsWith("youtu.be") && !seg.isEmpty() && ID.matcher(seg.get(0)).matches()) return seg.get(0);
            if (seg.size() >= 2 && (seg.get(0).equals("shorts") || seg.get(0).equals("live")
                    || seg.get(0).equals("embed")) && ID.matcher(seg.get(1)).matches()) {
                return seg.get(1);
            }
        } catch (Exception ignored) {
        }
        Matcher m = Pattern.compile("(?:v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{11})").matcher(url);
        return m.find() ? m.group(1) : null;
    }

    static String watchUrl(String id) {
        return "https://m.youtube.com/watch?v=" + id + "&adshield=1";
    }
}

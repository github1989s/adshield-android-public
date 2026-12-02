package com.adshield.app;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Holds the set of ad / tracker domains and checks whether a domain should be blocked. */
public final class Blocklist {

    /** Community-maintained list of ad, tracking and malware domains. */
    public static final String UPDATE_URL =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts";

    private static final String FILE_NAME = "blocklist.txt";

    private static volatile Set<String> domains = new HashSet<>();

    private Blocklist() {}

    public static int size() {
        return domains.size();
    }

    /** Loads the downloaded list if present, otherwise the list bundled in the app. */
    public static synchronized void load(Context ctx) {
        Set<String> set = new HashSet<>(100_000);
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        try (InputStream in = f.exists() ? new FileInputStream(f) : ctx.getAssets().open(FILE_NAME)) {
            readInto(in, set);
        } catch (Exception e) {
            // Downloaded file broken: fall back to the bundled copy.
            try (InputStream in = ctx.getAssets().open(FILE_NAME)) {
                readInto(in, set);
            } catch (Exception ignored) {
            }
        }
        domains = set;
    }

    /** Reads either plain domain lines or hosts-file lines ("0.0.0.0 domain"). */
    private static void readInto(InputStream in, Set<String> out) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null) {
            String d = parseLine(line);
            if (d != null) out.add(d);
        }
    }

    private static String parseLine(String line) {
        int hash = line.indexOf('#');
        if (hash >= 0) line = line.substring(0, hash);
        line = line.trim();
        if (line.isEmpty()) return null;
        String[] parts = line.split("\\s+");
        String d = parts.length >= 2 ? parts[1] : parts[0];
        d = d.toLowerCase(Locale.ROOT);
        if (d.equals("localhost") || d.equals("0.0.0.0") || d.equals("local")
                || d.equals("broadcasthost") || d.indexOf('.') < 0) {
            return null;
        }
        return d;
    }

    /** True if the domain or any parent domain is on the list. */
    public static boolean isBlocked(String domain) {
        Set<String> set = domains;
        String d = domain.toLowerCase(Locale.ROOT);
        while (true) {
            if (set.contains(d)) return true;
            int dot = d.indexOf('.');
            if (dot < 0 || d.indexOf('.', dot + 1) < 0) return false; // stop at "example.com"
            d = d.substring(dot + 1);
        }
    }

    /** Downloads the latest list. Returns the number of domains, or throws on failure. */
    public static int update(Context ctx) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(UPDATE_URL).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        Set<String> set = new HashSet<>(100_000);
        try (InputStream in = c.getInputStream()) {
            readInto(in, set);
        } finally {
            c.disconnect();
        }
        if (set.size() < 1000) throw new Exception("Downloaded list looks incomplete");

        File tmp = new File(ctx.getFilesDir(), FILE_NAME + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            for (String d : set) {
                w.write(d);
                w.write('\n');
            }
        }
        if (!tmp.renameTo(new File(ctx.getFilesDir(), FILE_NAME))) {
            throw new Exception("Could not save list");
        }
        domains = set;
        return set.size();
    }
}

package com.adshield.app;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Remembers recent DNS answers for a short time so repeated lookups are instant. */
final class DnsCache {

    private static final int MAX_ENTRIES = 3000;
    private static final long MAX_AGE_MS = 120_000; // 2 minutes
    private static final long MIN_AGE_MS = 10_000;

    private static final class Item {
        final byte[] response;
        final long expires;

        Item(byte[] r, long e) {
            response = r;
            expires = e;
        }
    }

    private final LinkedHashMap<String, Item> map = new LinkedHashMap<String, Item>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Item> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    /** Key = question section (name + type + class), lower-cased. */
    private static String key(byte[] q, int qEnd) {
        byte[] k = Arrays.copyOfRange(q, 12, qEnd);
        for (int i = 0; i < k.length; i++) if (k[i] >= 'A' && k[i] <= 'Z') k[i] += 32;
        return new String(k, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    synchronized byte[] get(byte[] query, int qEnd) {
        String k = key(query, qEnd);
        Item e = map.get(k);
        if (e == null) return null;
        if (System.currentTimeMillis() > e.expires) {
            map.remove(k);
            return null;
        }
        byte[] r = e.response.clone();
        r[0] = query[0]; // answer must carry the new query's ID
        r[1] = query[1];
        return r;
    }

    synchronized void put(byte[] query, int qEnd, byte[] response) {
        int rcode = response[3] & 0x0F;
        if (rcode != 0 || (response[2] & 0x02) != 0) return; // only good, non-truncated answers
        long ttl = Math.max(MIN_AGE_MS, Math.min(MAX_AGE_MS, minTtlMs(response)));
        map.put(key(query, qEnd), new Item(response.clone(), System.currentTimeMillis() + ttl));
    }

    synchronized void clear() {
        map.clear();
    }

    /** Smallest TTL among answer records (so we never keep an answer longer than allowed). */
    private static long minTtlMs(byte[] r) {
        try {
            int qd = ((r[4] & 0xFF) << 8) | (r[5] & 0xFF);
            int an = ((r[6] & 0xFF) << 8) | (r[7] & 0xFF);
            if (an == 0) return MIN_AGE_MS;
            int i = 12;
            for (int q = 0; q < qd; q++) i = skipName(r, i) + 4;
            long min = Long.MAX_VALUE;
            for (int a = 0; a < an; a++) {
                i = skipName(r, i);
                long ttl = ((long) (r[i + 4] & 0xFF) << 24) | ((r[i + 5] & 0xFF) << 16)
                        | ((r[i + 6] & 0xFF) << 8) | (r[i + 7] & 0xFF);
                min = Math.min(min, ttl * 1000);
                int rdLen = ((r[i + 8] & 0xFF) << 8) | (r[i + 9] & 0xFF);
                i += 10 + rdLen;
            }
            return min;
        } catch (Exception e) {
            return MIN_AGE_MS;
        }
    }

    private static int skipName(byte[] r, int i) {
        while (true) {
            int l = r[i] & 0xFF;
            if (l == 0) return i + 1;
            if ((l & 0xC0) == 0xC0) return i + 2;
            i += 1 + l;
        }
    }
}

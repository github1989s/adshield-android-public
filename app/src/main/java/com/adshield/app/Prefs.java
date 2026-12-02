package com.adshield.app;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("adshield", Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context c) {
        return sp(c).getBoolean("enabled", false);
    }

    static void setEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("enabled", v).apply();
    }

    /** Stop videos playing by themselves in the AdShield browser (default: off = autoplay). */
    static boolean blockAutoplay(Context c) {
        return sp(c).getBoolean("block_autoplay_v2", false);
    }

    static void setBlockAutoplay(Context c, boolean v) {
        sp(c).edit().putBoolean("block_autoplay_v2", v).apply();
    }
}

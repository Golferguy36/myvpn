package com.buddyapps.myvpn;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Which apps are routed through the VPN tunnel. */
public final class AppRules {

    public static final String KEY_ONLY = "onlyApps";
    public static final String KEY_APPS = "apps";

    private AppRules() {
    }

    public static boolean onlySelectedApps(Context ctx) {
        return ctx.getSharedPreferences(Blocklist.PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ONLY, false);
    }

    public static void setOnlySelectedApps(Context ctx, boolean on) {
        ctx.getSharedPreferences(Blocklist.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ONLY, on).apply();
    }

    public static Set<String> getApps(Context ctx) {
        Set<String> saved = ctx.getSharedPreferences(Blocklist.PREFS, Context.MODE_PRIVATE)
                .getStringSet(KEY_APPS, null);
        return saved == null ? new HashSet<String>() : new HashSet<>(saved);
    }

    public static void setApps(Context ctx, Set<String> packages) {
        ctx.getSharedPreferences(Blocklist.PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet(KEY_APPS, new HashSet<>(packages)).apply();
    }
}

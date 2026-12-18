package com.buddyapps.myvpn;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * All-time filtering statistics, kept in SharedPreferences and flushed
 * periodically from the service threads.
 */
public final class Stats {

    private static final String PREFS = "myvpn_stats";
    private static final String K_QUERIES = "queries";
    private static final String K_BLOCKED = "blocked";
    private static final String K_SINCE = "since";
    private static final String K_TOP = "top";
    private static final int FLUSH_EVERY = 25;

    private static boolean loaded = false;
    private static Context appCtx;
    private static long totalQueries = 0;
    private static long totalBlocked = 0;
    private static long since = 0;
    private static int pending = 0;
    private static final Map<String, Long> top = new HashMap<>();

    private Stats() {
    }

    public static synchronized void init(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (loaded) {
            return;
        }
        SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        totalQueries = sp.getLong(K_QUERIES, 0);
        totalBlocked = sp.getLong(K_BLOCKED, 0);
        since = sp.getLong(K_SINCE, 0);
        if (since == 0) {
            since = System.currentTimeMillis();
            sp.edit().putLong(K_SINCE, since).apply();
        }
        Set<String> saved = sp.getStringSet(K_TOP, null);
        if (saved != null) {
            for (String s : saved) {
                int t = s.indexOf('\t');
                if (t > 0) {
                    try {
                        top.put(s.substring(0, t), Long.parseLong(s.substring(t + 1)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        loaded = true;
    }

    public static synchronized void recordQuery(boolean blocked, String domain) {
        totalQueries++;
        if (blocked) {
            totalBlocked++;
            if (domain != null) {
                Long c = top.get(domain);
                top.put(domain, c == null ? 1L : c + 1L);
            }
        }
        if (++pending >= FLUSH_EVERY) {
            flushLocked();
        }
    }

    public static synchronized void flush() {
        if (loaded) {
            flushLocked();
        }
    }

    private static void flushLocked() {
        if (appCtx == null) {
            return;
        }
        pending = 0;
        Set<String> set = new HashSet<>();
        for (Map.Entry<String, Long> e : top.entrySet()) {
            set.add(e.getKey() + "\t" + e.getValue());
        }
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(K_QUERIES, totalQueries)
                .putLong(K_BLOCKED, totalBlocked)
                .putLong(K_SINCE, since)
                .putStringSet(K_TOP, set)
                .apply();
    }

    public static synchronized void reset(Context ctx) {
        if (ctx != null) {
            appCtx = ctx.getApplicationContext();
        }
        totalQueries = 0;
        totalBlocked = 0;
        top.clear();
        since = System.currentTimeMillis();
        pending = 0;
        loaded = true;
        flushLocked();
    }

    public static synchronized long queries() {
        return totalQueries;
    }

    public static synchronized long blocked() {
        return totalBlocked;
    }

    public static synchronized long since() {
        return since;
    }

    /** Top blocked domains, e.g. "doubleclick.net (12)", highest count first. */
    public static synchronized List<String> topBlocked(int max) {
        List<Map.Entry<String, Long>> list = new ArrayList<>(top.entrySet());
        Collections.sort(list, new Comparator<Map.Entry<String, Long>>() {
            @Override
            public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) {
                return Long.compare(b.getValue(), a.getValue());
            }
        });
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size() && i < max; i++) {
            out.add(list.get(i).getKey() + " (" + list.get(i).getValue() + ")");
        }
        return out;
    }
}

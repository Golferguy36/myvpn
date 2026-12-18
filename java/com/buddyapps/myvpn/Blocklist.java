package com.buddyapps.myvpn;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The DNS blocklist: a built-in set of ad/tracker domains plus the user's own
 * domains, matched on the domain itself and on every parent domain.
 */
public final class Blocklist {

    public static final String PREFS = "myvpn";
    public static final String KEY_FILTER = "filter";
    public static final String KEY_CUSTOM = "custom";
    public static final String KEY_ALLOW = "allow";

    /** Set from the checkbox in the app; the service reads it for every query. */
    public static volatile boolean filterEnabled = true;

    private static final Set<String> builtin = new HashSet<>();
    private static final Set<String> custom = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Set<String> allow = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static boolean loaded = false;

    private static final String[] BUILTIN = {
            // Google ads / analytics
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "googletagservices.com",
            "adservice.google.com", "ads.google.com", "app-measurement.com",
            "firebase-settings.crashlytics.com", "crashlytics.com",
            // mobile attribution / analytics
            "adjust.com", "appsflyer.com", "branch.io", "kochava.com", "singular.net",
            "amplitude.com", "mixpanel.com", "segment.io", "segment.com",
            "fullstory.com", "hotjar.com", "hotjar.io", "mouseflow.com",
            "scorecardresearch.com", "quantserve.com", "quantcount.com",
            "chartbeat.com", "comscore.com", "omtrdc.net", "demdex.net",
            "everesttech.net", "adobedtm.com", "2o7.net", "flurry.com",
            "umeng.com", "umengcloud.com", "talkingdata.com", "talkingdata.net",
            "sensorsdata.cn", "growingio.com", "tenjin.io", "applog.uc.cn",
            // ad exchanges / networks
            "adsrvr.org", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
            "revcontent.com", "mgid.com", "zergnet.com", "adnxs.com", "pubmatic.com",
            "rubiconproject.com", "openx.net", "casalemedia.com", "contextweb.com",
            "gumgum.com", "sharethrough.com", "teads.tv", "smartadserver.com",
            "adform.net", "flashtalking.com", "serving-sys.com", "mediaplex.com",
            "mathtag.com", "turn.com", "bluekai.com", "exelator.com", "krxd.net",
            "agkn.com", "adsafeprotected.com", "moatads.com", "integralads.com",
            "advertising.com", "ads.yahoo.com",
            // mobile ad SDKs
            "mopub.com", "inmobi.com", "applovin.com", "unityads.unity3d.com",
            "vungle.com", "chartboost.com", "supersonicads.com", "ironsrc.com",
            "startapp.com", "tapjoy.com", "adcolony.com", "fyber.com",
            "smaato.net", "mobvista.com", "mintegral.net", "pangle.io",
            "appnext.com", "digitalturbine.com", "millennialmedia.com",
            // social ads
            "ads.twitter.com", "ads.facebook.com", "an.facebook.com",
            "pixel.facebook.com", "ads.linkedin.com", "ads.pinterest.com",
            "pixel.pinterest.com", "ads.tiktok.com", "analytics.tiktok.com",
            "ads-sg.tiktok.com", "log.byteoversea.com", "ads.reddit.com",
            "alb.reddit.com", "events.reddit.com", "adeventtracker.spotify.com",
            "bat.bing.com", "clarity.ms", "ad.xiaomi.com", "ad.intl.xiaomi.com",
            "device-metrics-us.amazon.com", "ads.yahoo.com", "gdt.qq.com", "e.qq.com"
    };

    private Blocklist() {
    }

    public static synchronized void init(Context ctx) {
        if (!loaded) {
            // A bundled list of popular ad, tracker and telemetry domains
            // (HaGeZi's Multi LIGHT, wildcard entries without the "*." prefix).
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    ctx.getAssets().open("blocklist.txt"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String d = line.trim().toLowerCase(Locale.US);
                    if (d.startsWith("*.")) {
                        d = d.substring(2);
                    }
                    if (d.length() > 2 && d.indexOf('.') > 0 && d.length() < 254
                            && d.indexOf(' ') < 0 && d.indexOf('\t') < 0) {
                        builtin.add(d);
                    }
                }
            } catch (Exception ignored) {
            }
            for (String d : BUILTIN) {
                builtin.add(d);
            }
            loaded = true;
        }
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        filterEnabled = sp.getBoolean(KEY_FILTER, true);
        custom.clear();
        Set<String> saved = sp.getStringSet(KEY_CUSTOM, null);
        if (saved != null) {
            for (String d : saved) {
                String n = normalize(d);
                if (n != null) {
                    custom.add(n);
                }
            }
        }
        allow.clear();
        Set<String> savedAllow = sp.getStringSet(KEY_ALLOW, null);
        if (savedAllow != null) {
            for (String d : savedAllow) {
                String n = normalize(d);
                if (n != null) {
                    allow.add(n);
                }
            }
        }
    }

    /** " https://Ads.Example.com/path " -> "ads.example.com" */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String d = raw.trim().toLowerCase(Locale.US);
        int scheme = d.indexOf("://");
        if (scheme >= 0) {
            d = d.substring(scheme + 3);
        }
        int cut = d.length();
        for (char c : new char[]{'/', '?', '#', ':', ' '}) {
            int i = d.indexOf(c);
            if (i >= 0 && i < cut) {
                cut = i;
            }
        }
        d = d.substring(0, cut);
        while (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        if (d.isEmpty() || d.indexOf('.') < 0 || d.length() > 253) {
            return null;
        }
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_';
            if (!ok) {
                return null;
            }
        }
        return d;
    }

    /** True when the domain or one of its parent domains is on the allowlist. */
    public static boolean isAllowed(String domain) {
        if (allow.isEmpty()) {
            return false;
        }
        String d = domain.toLowerCase(Locale.US);
        while (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        while (true) {
            if (allow.contains(d)) {
                return true;
            }
            int i = d.indexOf('.');
            if (i < 0) {
                return false;
            }
            d = d.substring(i + 1);
        }
    }

    /** True when the domain or one of its parent domains is on the list. */
    public static boolean isBlocked(String domain) {
        if (!filterEnabled) {
            return false;
        }
        if (isAllowed(domain)) {
            return false;
        }
        String d = domain.toLowerCase(Locale.US);
        while (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        while (true) {
            if (builtin.contains(d) || custom.contains(d)) {
                return true;
            }
            int i = d.indexOf('.');
            if (i < 0) {
                return false;
            }
            d = d.substring(i + 1);
        }
    }

    public static int size() {
        return builtin.size() + custom.size();
    }

    public static Set<String> getCustom() {
        return new TreeSet<>(custom);
    }

    public static void addCustom(Context ctx, String raw) {
        String d = normalize(raw);
        if (d == null) {
            return;
        }
        custom.add(d);
        saveCustom(ctx);
    }

    public static void removeCustom(Context ctx, String domain) {
        custom.remove(domain);
        saveCustom(ctx);
    }

    public static void setFiltering(Context ctx, boolean on) {
        filterEnabled = on;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_FILTER, on).apply();
    }

    private static void saveCustom(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet(KEY_CUSTOM, new HashSet<>(custom)).apply();
    }

    public static Set<String> getAllow() {
        return new TreeSet<>(allow);
    }

    public static void addAllow(Context ctx, String raw) {
        String d = normalize(raw);
        if (d == null) {
            return;
        }
        allow.add(d);
        saveAllow(ctx);
    }

    public static void removeAllow(Context ctx, String domain) {
        allow.remove(domain);
        saveAllow(ctx);
    }

    private static void saveAllow(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet(KEY_ALLOW, new HashSet<>(allow)).apply();
    }
}

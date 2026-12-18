package com.buddyapps.myvpn;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.format.DateFormat;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_VPN = 1;
    private static final int REQ_NOTIF = 2;

    private TextView statusView;
    private TextView detailView;
    private TextView statsView;
    private TextView logView;
    private TextView topView;
    private Button toggleButton;
    private CheckBox filterBox;
    private LinearLayout customList;
    private LinearLayout allowList;
    private CheckBox cbApps;
    private Button appsButton;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 600);
        }
    };

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Blocklist.init(this);
        Stats.init(this);
        setContentView(buildUi());
        askNotificationPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Blocklist.init(this);
        Stats.init(this);
        filterBox.setChecked(Blocklist.filterEnabled);
        rebuildCustomList();
        rebuildAllowList();
        updateAppViews();
        refresh();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        Stats.flush();
    }

    // ------------------------------------------------------------------
    // UI
    // ------------------------------------------------------------------

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("MyVPN");
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("On-device VPN — DNS filtering, no server, no account");
        sub.setTextSize(13);
        sub.setTextColor(Color.GRAY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = dp(20);
        root.addView(sub, subLp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackgroundColor(0xFF1B1B1B);
        root.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusView = new TextView(this);
        statusView.setTextSize(22);
        statusView.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(statusView);

        detailView = new TextView(this);
        detailView.setTextSize(13);
        detailView.setTextColor(Color.LTGRAY);
        card.addView(detailView);

        statsView = new TextView(this);
        statsView.setTextSize(13);
        statsView.setTextColor(Color.LTGRAY);
        statsView.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsLp.topMargin = dp(10);
        card.addView(statsView, statsLp);

        toggleButton = new Button(this);
        toggleButton.setTextSize(17);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        btnLp.topMargin = dp(18);
        root.addView(toggleButton, btnLp);
        toggleButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onToggleClicked();
            }
        });

        filterBox = new CheckBox(this);
        filterBox.setText("Block ads and trackers");
        filterBox.setTextSize(15);
        filterBox.setChecked(Blocklist.filterEnabled);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.topMargin = dp(14);
        root.addView(filterBox, cbLp);
        filterBox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Blocklist.setFiltering(MainActivity.this, filterBox.isChecked());
            }
        });

        root.addView(sectionLabel("Blocked traffic (newest first)"));
        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextColor(0xFF9CCC65);
        logView.setPadding(dp(12), dp(10), dp(12), dp(10));
        logView.setBackgroundColor(0xFF141414);
        logView.setVerticalScrollBarEnabled(true);
        logView.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        logView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent event) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                if (event.getAction() == android.view.MotionEvent.ACTION_UP
                        || event.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                return false;
            }
        });
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(320));
        logLp.topMargin = dp(6);
        root.addView(logView, logLp);

        root.addView(sectionLabel("Top blocked domains"));
        topView = new TextView(this);
        topView.setTextSize(13);
        topView.setTypeface(Typeface.MONOSPACE);
        topView.setTextColor(Color.LTGRAY);
        topView.setPadding(dp(12), dp(10), dp(12), dp(10));
        topView.setBackgroundColor(0xFF141414);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.topMargin = dp(6);
        root.addView(topView, topLp);

        Button resetStats = new Button(this);
        resetStats.setText("Reset statistics");
        resetStats.setTextSize(12);
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetLp.topMargin = dp(4);
        root.addView(resetStats, resetLp);
        resetStats.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LocalVpnService.resetStats();
                Stats.reset(MainActivity.this);
                refresh();
            }
        });

        // --- allowlist ---
        root.addView(sectionLabel("Always allowed (never blocked)"));
        allowList = new LinearLayout(this);
        allowList.setOrientation(LinearLayout.VERTICAL);
        root.addView(allowList);

        LinearLayout allowRow = new LinearLayout(this);
        allowRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams allowRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        allowRowLp.topMargin = dp(8);
        root.addView(allowRow, allowRowLp);

        final EditText allowInput = new EditText(this);
        allowInput.setHint("example.com");
        allowInput.setTextSize(14);
        allowInput.setSingleLine(true);
        allowInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        allowRow.addView(allowInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button allowBtn = new Button(this);
        allowBtn.setText("Allow");
        allowRow.addView(allowBtn);
        allowBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String raw = allowInput.getText().toString();
                if (Blocklist.normalize(raw) == null) {
                    Toast.makeText(MainActivity.this, "That doesn't look like a domain",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                Blocklist.addAllow(MainActivity.this, raw);
                allowInput.setText("");
                rebuildAllowList();
            }
        });

        // --- custom blocklist ---
        root.addView(sectionLabel("Your blocked domains"));
        customList = new LinearLayout(this);
        customList.setOrientation(LinearLayout.VERTICAL);
        root.addView(customList);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.topMargin = dp(8);
        root.addView(addRow, addLp);

        final EditText input = new EditText(this);
        input.setHint("ads.example.com");
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addRow.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button add = new Button(this);
        add.setText("Block");
        addRow.addView(add);
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String raw = input.getText().toString();
                if (Blocklist.normalize(raw) == null) {
                    Toast.makeText(MainActivity.this, "That doesn't look like a domain",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                Blocklist.addCustom(MainActivity.this, raw);
                input.setText("");
                rebuildCustomList();
            }
        });

        // --- per-app routing ---
        root.addView(sectionLabel("Apps using the VPN"));
        cbApps = new CheckBox(this);
        cbApps.setText("Only selected apps use the VPN");
        cbApps.setTextSize(15);
        root.addView(cbApps);
        cbApps.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRules.setOnlySelectedApps(MainActivity.this, cbApps.isChecked());
                updateAppViews();
                if (cbApps.isChecked() && AppRules.getApps(MainActivity.this).isEmpty()) {
                    showAppChooser();
                } else {
                    applyAppRulesIfConnected();
                }
            }
        });

        appsButton = new Button(this);
        appsButton.setTextSize(14);
        LinearLayout.LayoutParams appsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        appsLp.topMargin = dp(8);
        root.addView(appsButton, appsLp);
        appsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAppChooser();
            }
        });

        TextView footer = new TextView(this);
        footer.setText(Blocklist.size() + " domains on the blocklist (ads, trackers, telemetry).\n"
                + "Only DNS is routed through the tunnel; all other traffic goes straight to the "
                + "network. Allowed queries are resolved by 1.1.1.1 or 8.8.8.8. Apps using their own "
                + "encrypted DNS (DoH) are not filtered.");
        footer.setTextSize(11);
        footer.setTextColor(Color.GRAY);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footLp.topMargin = dp(24);
        root.addView(footer, footLp);

        return scroll;
    }

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(20);
        tv.setLayoutParams(lp);
        return tv;
    }

    // ------------------------------------------------------------------
    // actions
    // ------------------------------------------------------------------

    private void onToggleClicked() {
        Log.i("MyVPN", "toggle clicked, connected=" + LocalVpnService.connected);
        if (LocalVpnService.connected) {
            Intent stop = new Intent(this, LocalVpnService.class)
                    .setAction(LocalVpnService.ACTION_STOP);
            startService(stop);
            return;
        }
        Intent prepare = VpnService.prepare(this);
        Log.i("MyVPN", "prepare() returned " + prepare);
        if (prepare != null) {
            startActivityForResult(prepare, REQ_VPN);
        } else {
            startVpn();
        }
    }

    private void startVpn() {
        Intent start = new Intent(this, LocalVpnService.class)
                .setAction(LocalVpnService.ACTION_START);
        try {
            Log.i("MyVPN", "starting service");
            startService(start);
        } catch (Throwable e) {
            Log.e("MyVPN", "startService failed", e);
            LocalVpnService.lastError = "startService: " + e;
            Toast.makeText(this, "Could not start: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Log.i("MyVPN", "onActivityResult req=" + requestCode + " result=" + resultCode);
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                startVpn();
            } else {
                Toast.makeText(this, "VPN permission was not granted", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
        }
    }

    // ------------------------------------------------------------------
    // per-app selection
    // ------------------------------------------------------------------

    private static final class AppEntry {
        final String label;
        final String pkg;

        AppEntry(String label, String pkg) {
            this.label = label;
            this.pkg = pkg;
        }
    }

    private List<AppEntry> loadLaunchableApps() {
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = null;
        try {
            ris = getPackageManager().queryIntentActivities(main, 0);
        } catch (Exception ignored) {
        }
        Map<String, String> byPkg = new HashMap<>();
        if (ris != null) {
            PackageManager pm = getPackageManager();
            for (ResolveInfo ri : ris) {
                if (ri == null || ri.activityInfo == null) {
                    continue;
                }
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName()) || byPkg.containsKey(pkg)) {
                    continue;
                }
                CharSequence l = null;
                try {
                    l = ri.loadLabel(pm);
                } catch (Exception ignored) {
                }
                String label = l == null ? pkg : l.toString().trim();
                if (label.isEmpty()) {
                    label = pkg;
                }
                byPkg.put(pkg, label);
            }
        }
        List<AppEntry> out = new ArrayList<>();
        for (Map.Entry<String, String> e : byPkg.entrySet()) {
            out.add(new AppEntry(e.getValue(), e.getKey()));
        }
        Collections.sort(out, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                int c = a.label.compareToIgnoreCase(b.label);
                return c != 0 ? c : a.pkg.compareToIgnoreCase(b.pkg);
            }
        });
        return out;
    }

    private void showAppChooser() {
        final List<AppEntry> entries = loadLaunchableApps();
        if (entries.isEmpty()) {
            Toast.makeText(this, "No apps found", Toast.LENGTH_SHORT).show();
            return;
        }
        final CharSequence[] labels = new CharSequence[entries.size()];
        final boolean[] checked = new boolean[entries.size()];
        Set<String> selected = AppRules.getApps(this);
        for (int i = 0; i < entries.size(); i++) {
            labels[i] = entries.get(i).label;
            checked[i] = selected.contains(entries.get(i).pkg);
        }
        new AlertDialog.Builder(this)
                .setTitle("Apps using the VPN")
                .setMultiChoiceItems(labels, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }
                })
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Set<String> chosen = new HashSet<>();
                        for (int i = 0; i < entries.size(); i++) {
                            if (checked[i]) {
                                chosen.add(entries.get(i).pkg);
                            }
                        }
                        AppRules.setApps(MainActivity.this, chosen);
                        updateAppViews();
                        applyAppSelectionIfConnected();
                    }
                })
                .setNeutralButton("Clear", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        AppRules.setApps(MainActivity.this, new HashSet<String>());
                        updateAppViews();
                        applyAppSelectionIfConnected();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updateAppViews() {
        if (cbApps != null) {
            cbApps.setChecked(AppRules.onlySelectedApps(this));
        }
        if (appsButton != null) {
            int n = AppRules.getApps(this).size();
            appsButton.setText("Choose apps (" + n + " selected)");
        }
    }

    private void applyAppRulesIfConnected() {
        if (LocalVpnService.connected) {
            restartVpnService();
        }
    }

    /** A changed app selection only matters when the selected-only mode is on. */
    private void applyAppSelectionIfConnected() {
        if (LocalVpnService.connected && AppRules.onlySelectedApps(this)) {
            restartVpnService();
        }
    }

    private void restartVpnService() {
        Intent r = new Intent(this, LocalVpnService.class)
                .setAction(LocalVpnService.ACTION_RESTART);
        try {
            startService(r);
            Toast.makeText(this, "Reconnecting to apply app selection", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(this, "Could not restart VPN: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------
    // refresh
    // ------------------------------------------------------------------

    private void refresh() {
        boolean on = LocalVpnService.connected;
        statusView.setText(on ? "Connected" : "Disconnected");
        statusView.setTextColor(on ? 0xFF66BB6A : 0xFFEF5350);
        toggleButton.setText(on ? "Disconnect VPN" : "Connect VPN");

        int count = Blocklist.size();
        String detail = "DNS filter \u00b7 " + count + " built-in blocked domains";
        if (!Blocklist.filterEnabled) {
            detail += " \u00b7 filtering off";
        }
        if (LocalVpnService.lastError != null && !on) {
            detail += "\nLast error: " + LocalVpnService.lastError;
        }
        detailView.setText(detail);

        long allTimeQ = Stats.queries();
        long allTimeB = Stats.blocked();
        long sessionQ = LocalVpnService.totalQueries.get();
        long sessionB = LocalVpnService.blockedQueries.get();
        String since = DateFormat.format("MMM d, yyyy", new Date(Stats.since())).toString();
        StringBuilder sb = new StringBuilder();
        sb.append("This session: ").append(sessionQ).append(" queries, ")
                .append(sessionB).append(" blocked\n");
        sb.append("All time (since ").append(since).append("): ")
                .append(allTimeQ).append(" queries, ").append(allTimeB).append(" blocked");
        statsView.setText(sb.toString());

        List<String> top = Stats.topBlocked(15);
        if (top.isEmpty()) {
            topView.setText("(none yet)");
        } else {
            StringBuilder t = new StringBuilder();
            for (int i = 0; i < top.size(); i++) {
                if (i > 0) t.append('\n');
                t.append(top.get(i));
            }
            topView.setText(t.toString());
        }

        List<String> recent = LocalVpnService.getRecentBlocked();
        if (recent.isEmpty()) {
            logView.setText("No blocked requests yet.\n"
                    + "Blocked traffic will appear here live (newest first).");
        } else {
            StringBuilder log = new StringBuilder();
            for (int i = recent.size() - 1; i >= 0; i--) {
                if (log.length() > 0) log.append('\n');
                log.append(recent.get(i));
            }
            logView.setText(log.toString());
        }
    }

    private void onToggleClicked() {
        Log.i("MyVPN", "toggle clicked, connected=" + LocalVpnService.connected);
        if (LocalVpnService.connected) {
            Intent stop = new Intent(this, LocalVpnService.class)
                    .setAction(LocalVpnService.ACTION_STOP);
            startService(stop);
            return;
        }
        Intent prepare = VpnService.prepare(this);
        Log.i("MyVPN", "prepare() returned " + prepare);
        if (prepare != null) {
            startActivityForResult(prepare, REQ_VPN);
        } else {
            startVpn();
        }
    }

    private void startVpn() {
        Intent start = new Intent(this, LocalVpnService.class)
                .setAction(LocalVpnService.ACTION_START);
        try {
            Log.i("MyVPN", "starting service");
            startService(start);
        } catch (Throwable e) {
            Log.e("MyVPN", "startService failed", e);
            LocalVpnService.lastError = "startService: " + e;
            Toast.makeText(this, "Could not start: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Log.i("MyVPN", "onActivityResult req=" + requestCode + " result=" + resultCode);
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                startVpn();
            } else {
                Toast.makeText(this, "VPN permission was not granted", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
        }
    }

    // ------------------------------------------------------------------
    // per-app selection
    // ------------------------------------------------------------------

    private static final class AppEntry {
        final String label;
        final String pkg;

        AppEntry(String label, String pkg) {
            this.label = label;
            this.pkg = pkg;
        }
    }

    private List<AppEntry> loadLaunchableApps() {
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = null;
        try {
            ris = getPackageManager().queryIntentActivities(main, 0);
        } catch (Exception ignored) {
        }
        Map<String, String> byPkg = new HashMap<>();
        if (ris != null) {
            PackageManager pm = getPackageManager();
            for (ResolveInfo ri : ris) {
                if (ri == null || ri.activityInfo == null) {
                    continue;
                }
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName()) || byPkg.containsKey(pkg)) {
                    continue;
                }
                CharSequence l = null;
                try {
                    l = ri.loadLabel(pm);
                } catch (Exception ignored) {
                }
                String label = l == null ? pkg : l.toString().trim();
                if (label.isEmpty()) {
                    label = pkg;
                }
                byPkg.put(pkg, label);
            }
        }
        List<AppEntry> out = new ArrayList<>();
        for (Map.Entry<String, String> e : byPkg.entrySet()) {
            out.add(new AppEntry(e.getValue(), e.getKey()));
        }
        Collections.sort(out, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                int c = a.label.compareToIgnoreCase(b.label);
                return c != 0 ? c : a.pkg.compareToIgnoreCase(b.pkg);
            }
        });
        return out;
    }

    private void showAppChooser() {
        final List<AppEntry> entries = loadLaunchableApps();
        if (entries.isEmpty()) {
            Toast.makeText(this, "No apps found", Toast.LENGTH_SHORT).show();
            return;
        }
        final CharSequence[] labels = new CharSequence[entries.size()];
        final boolean[] checked = new boolean[entries.size()];
        Set<String> selected = AppRules.getApps(this);
        for (int i = 0; i < entries.size(); i++) {
            labels[i] = entries.get(i).label;
            checked[i] = selected.contains(entries.get(i).pkg);
        }
        new AlertDialog.Builder(this)
                .setTitle("Apps using the VPN")
                .setMultiChoiceItems(labels, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }
                })
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Set<String> chosen = new HashSet<>();
                        for (int i = 0; i < entries.size(); i++) {
                            if (checked[i]) {
                                chosen.add(entries.get(i).pkg);
                            }
                        }
                        AppRules.setApps(MainActivity.this, chosen);
                        updateAppViews();
                        applyAppSelectionIfConnected();
                    }
                })
                .setNeutralButton("Clear", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        AppRules.setApps(MainActivity.this, new HashSet<String>());
                        updateAppViews();
                        applyAppSelectionIfConnected();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updateAppViews() {
        if (cbApps != null) {
            cbApps.setChecked(AppRules.onlySelectedApps(this));
        }
        if (appsButton != null) {
            int n = AppRules.getApps(this).size();
            appsButton.setText("Choose apps (" + n + " selected)");
        }
    }

    private void applyAppRulesIfConnected() {
        if (LocalVpnService.connected) {
            restartVpnService();
        }
    }

    /** A changed app selection only matters when the selected-only mode is on. */
    private void applyAppSelectionIfConnected() {
        if (LocalVpnService.connected && AppRules.onlySelectedApps(this)) {
            restartVpnService();
        }
    }

    private void restartVpnService() {
        Intent r = new Intent(this, LocalVpnService.class)
                .setAction(LocalVpnService.ACTION_RESTART);
        try {
            startService(r);
            Toast.makeText(this, "Reconnecting to apply app selection", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(this, "Could not restart VPN: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------
    // refresh
    // ------------------------------------------------------------------

    private void refresh() {
        boolean on = LocalVpnService.connected;
        if (on) {
            statusView.setText("Connected");
            statusView.setTextColor(0xFF66BB6A);
            detailView.setText(Blocklist.filterEnabled
                    ? "Filtering DNS through the local tunnel"
                    : "Tunnel is on, filtering is off");
            toggleButton.setText("Turn off VPN");
        } else {
            statusView.setText("Disconnected");
            statusView.setTextColor(Color.GRAY);
            detailView.setText(LocalVpnService.lastError != null
                    ? "Last error: " + LocalVpnService.lastError
                    : "Tap below to start the local tunnel");
            toggleButton.setText("Turn on VPN");
        }
        long total = LocalVpnService.totalQueries.get();
        long blocked = LocalVpnService.blockedQueries.get();
        long aq = Stats.queries();
        long ab = Stats.blocked();
        String since = DateFormat.getDateFormat(this).format(new Date(Stats.since()));
        statsView.setText("This session: " + total + " queries · " + blocked + " blocked · "
                + Math.max(0, total - blocked) + " allowed\n"
                + "All-time: " + aq + " queries · " + ab + " blocked · "
                + Math.max(0, aq - ab) + " allowed since " + since);

        List<String> recent = LocalVpnService.getRecentBlocked();
        if (recent.isEmpty()) {
            logView.setText("Nothing blocked yet.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < recent.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                sb.append(recent.get(i));
            }
            logView.setText(sb.toString());
        }

        List<String> top = Stats.topBlocked(6);
        if (top.isEmpty()) {
            topView.setText("Top blocked all-time: none yet");
        } else {
            StringBuilder sb = new StringBuilder("Top blocked all-time: ");
            for (int i = 0; i < top.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(top.get(i));
            }
            topView.setText(sb.toString());
        }
    }

    private void rebuildAllowList() {
        if (allowList == null) {
            return;
        }
        allowList.removeAllViews();
        Set<String> domains = Blocklist.getAllow();
        if (domains.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("None yet — allow a domain below.");
            empty.setTextSize(12);
            empty.setTextColor(Color.GRAY);
            allowList.addView(empty);
            return;
        }
        for (final String domain : domains) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView name = new TextView(this);
            name.setText(domain);
            name.setTextSize(13);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button remove = new Button(this);
            remove.setText("Remove");
            remove.setTextSize(11);
            row.addView(remove);
            remove.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Blocklist.removeAllow(MainActivity.this, domain);
                    rebuildAllowList();
                }
            });
            allowList.addView(row);
        }
    }

    private void rebuildCustomList() {
        if (customList == null) {
            return;
        }
        customList.removeAllViews();
        Set<String> domains = Blocklist.getCustom();
        if (domains.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("None yet — add a domain below.");
            empty.setTextSize(12);
            empty.setTextColor(Color.GRAY);
            customList.addView(empty);
            return;
        }
        for (final String domain : domains) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView name = new TextView(this);
            name.setText(domain);
            name.setTextSize(13);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button remove = new Button(this);
            remove.setText("Remove");
            remove.setTextSize(11);
            row.addView(remove);
            remove.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmRemove(domain);
                }
            });
            customList.addView(row);
        }
    }

    private void confirmRemove(final String domain) {
        new AlertDialog.Builder(this)
                .setMessage("Stop blocking " + domain + "?")
                .setPositiveButton("Remove", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Blocklist.removeCustom(MainActivity.this, domain);
                        rebuildCustomList();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}

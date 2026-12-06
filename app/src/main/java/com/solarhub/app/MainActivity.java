package com.solarhub.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import com.solarhub.app.core.Diag;
import com.solarhub.app.core.Json;
import com.solarhub.app.core.Settings;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/** The dashboard. The screens are a local web page (assets/ui/index.html) talking to this bridge. */
public class MainActivity extends Activity {
    private static final int REQ_SOLIS_LOGIN = 11;
    private static final int REQ_NOTIFY = 12;
    private static final int REQ_BACKUP_CREATE = 13;
    private static final int REQ_RESTORE = 14;
    private WebView web;
    private androidx.swiperefreshlayout.widget.SwipeRefreshLayout swipe;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean refreshing;

    boolean systemDark() {
        return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    static boolean darkFor(String theme, boolean systemDark) {
        return "dark".equals(theme) || ("auto".equals(theme) && systemDark);
    }

    /** Colours the parts outside the page (behind the status and navigation bars) to match the theme. */
    @SuppressWarnings("deprecation")
    void applyNativeTheme() {
        boolean dark = darkFor(new Store(this).settings().theme, systemDark());
        int bg = dark ? Color.BLACK : Color.parseColor("#EEF1EC");
        getWindow().getDecorView().setBackgroundColor(bg);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        if (swipe != null) {
            swipe.setBackgroundColor(bg);
            swipe.setProgressBackgroundColorSchemeColor(dark ? Color.parseColor("#1C1C1C") : Color.WHITE);
            swipe.setColorSchemeColors(Color.parseColor(dark ? "#F5A524" : "#E8890C"), Color.parseColor(dark ? "#E8ECF1" : "#13233B"));
        }
        if (web != null) web.setBackgroundColor(bg);
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(dark ? 0 : light, light);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(dark ? 0
                    : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyNativeTheme();          // the phone switched between light and dark
        pushState();
        SolarWidget.updateAll(this);
    }

    /** Keeps content clear of the status bar, navigation bar and keyboard (Android 15 draws edge to edge). */
    static void fitSystemBars(View root) {
        if (Build.VERSION.SDK_INT < 30) return;
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                android.graphics.Insets b = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
                return WindowInsets.CONSUMED;
            }
        });
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new Store(this).loadDiag();
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#EEF1EC"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "Android");

        // Pull down on the page to fetch fresh figures.
        swipe = new androidx.swiperefreshlayout.widget.SwipeRefreshLayout(this);
        swipe.addView(web, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        swipe.setColorSchemeColors(Color.parseColor("#E8890C"), Color.parseColor("#13233B"));
        swipe.setOnRefreshListener(new androidx.swiperefreshlayout.widget.SwipeRefreshLayout.OnRefreshListener() {
            @Override public void onRefresh() {
                // If a refresh is already running, its end also stops this spinner.
                if (!refreshing) startRefresh("pull to refresh", true);
            }
        });
        setContentView(swipe);
        fitSystemBars(swipe);
        applyNativeTheme();
        web.loadUrl("file:///android_asset/ui/index.html");

        Notifier.ensureChannel(this);
        RefreshJobService.schedule(this);
        askNotificationsOnce();
    }

    private void askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33 || Notifier.allowed(this)) return;
        android.content.SharedPreferences p = getSharedPreferences("solarhub_ui", MODE_PRIVATE);
        if (p.getBoolean("asked_notify", false)) return;
        p.edit().putBoolean("asked_notify", true).apply();
        requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, REQ_NOTIFY);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("window.onAppResume && window.onAppResume()", null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SOLIS_LOGIN) {
            pushState();
            if (resultCode == RESULT_OK) startRefresh("after SolisCloud sign-in", true);
        } else if (requestCode == REQ_BACKUP_CREATE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final android.net.Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception e) {
                Diag.log("Backup", "could not keep access to the file: " + e);
            }
            new Store(this).setBackupUri(uri.toString());
            writeBackup(uri);
        } else if (requestCode == REQ_RESTORE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final android.net.Uri uri = data.getData();
            Refresher.POOL.execute(new Runnable() {
                @Override public void run() {
                    try {
                        String msg = BackupIO.restore(MainActivity.this, uri);
                        Refresher.recompute(MainActivity.this);
                        RefreshJobService.schedule(MainActivity.this);
                        toast(msg);
                    } catch (Exception e) {
                        toast(e instanceof IllegalArgumentException ? e.getMessage() : "Could not read that file (" + e.getClass().getSimpleName() + ")");
                    }
                    pushState();
                }
            });
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        pushState();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack ? window.onBack() : false", new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String handled) {
                if (!"true".equals(handled)) MainActivity.super.onBackPressed();
            }
        });
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ state for the page

    String stateJson() {
        Store st = new Store(this);
        Settings settings = st.settings();
        long loginAt = st.solisLoginAtMs();
        Map<String, Object> accounts = Json.map(
                "semsEmail", st.semsEmail(),
                "semsHasPassword", st.semsPassword() != null,
                "solisEmail", st.solisEmail(),
                "solisHasPassword", st.solisPassword() != null,
                "solisKeyId", st.solisKeyId(),
                "solisHasApiKey", st.hasSolisApiKey(),
                "solisLoginAtMs", (double) loginAt,
                "solisSessionEndsMs", loginAt == 0 ? null : (double) (loginAt + SolisWeb.SESSION_DAYS * 86_400_000L),
                "solisStationName", settings.solisStationName);
        String version;
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            @SuppressWarnings("deprecation")
            long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            version = pi.versionName + " (build " + code + ")";
        } catch (Exception e) {
            version = "?";
        }
        Map<String, Object> backup = Json.map(
                "hasFile", !st.backupUri().isEmpty(),
                "lastBackupMs", st.lastBackupMs() == 0 ? null : (double) st.lastBackupMs(),
                "error", st.lastBackupError().isEmpty() ? null : st.lastBackupError());
        return Json.stringify(Json.map(
                "backup", backup,
                "combined", st.combined(),
                "settings", settings.toMap(),
                "accounts", accounts,
                "notificationsAllowed", Notifier.allowed(this),
                "refreshing", refreshing,
                "systemDark", systemDark(),
                "version", version));
    }

    void pushState() {
        final String json = stateJson();
        main.post(new Runnable() {
            @Override public void run() {
                if (web != null) web.evaluateJavascript("window.onData && window.onData(" + json + ")", null);
            }
        });
    }

    void writeBackup(final android.net.Uri uri) {
        Refresher.POOL.execute(new Runnable() {
            @Override public void run() {
                Store st = new Store(MainActivity.this);
                try {
                    BackupIO.write(MainActivity.this, uri);
                    st.setBackupResult(System.currentTimeMillis(), null);
                    toast("Backup saved");
                } catch (Exception e) {
                    st.setBackupResult(0, "The backup could not be saved (" + e.getClass().getSimpleName() + ")");
                    toast("The backup could not be saved");
                    Diag.log("Backup", "write failed: " + e);
                }
                pushState();
            }
        });
    }

    void startRefresh(String reason) {
        startRefresh(reason, false);
    }

    /** @param force also fetch SolisCloud during its night-time pause */
    void startRefresh(String reason, boolean force) {
        refreshing = true;
        pushState();
        Refresher.run(this, reason, force, new Refresher.Done() {
            @Override public void done(Map<String, Object> combined) {
                refreshing = false;
                if (swipe != null) swipe.setRefreshing(false);
                pushState();
            }
        });
    }

    // ------------------------------------------------------------------ bridge

    /** Methods the page can call as Android.xxx(). They run on a background thread. */
    class Bridge {
        @JavascriptInterface
        public String getState() { return stateJson(); }

        /** Asked before the page draws, so it can start in the right theme. */
        @JavascriptInterface
        public boolean isDark() { return darkFor(new Store(MainActivity.this).settings().theme, systemDark()); }

        /** Automatic refresh (app opened, every few minutes while open). */
        @JavascriptInterface
        public void refresh() {
            main.post(new Runnable() {
                @Override public void run() { if (!refreshing) startRefresh("app"); }
            });
        }

        /** The Refresh button: fetch everything now. */
        @JavascriptInterface
        public void forceRefresh() {
            main.post(new Runnable() {
                @Override public void run() { if (!refreshing) startRefresh("refresh button", true); }
            });
        }

        @JavascriptInterface
        public void saveSettings(String json) {
            Store st = new Store(MainActivity.this);
            Settings old = st.settings();
            Settings s = Settings.fromMap(Json.parseObject(json));
            s.solisStationId = old.solisStationId;       // chosen at sign-in, not on this form
            s.solisStationName = old.solisStationName;
            s.paidDueDates = old.paidDueDates;           // set with Mark as paid
            s.billTrackingSince = old.billTrackingSince;
            st.saveSettings(s);
            RefreshJobService.schedule(MainActivity.this);
            toast("Settings saved");
            if (!s.theme.equals(old.theme)) {
                main.post(new Runnable() {
                    @Override public void run() {
                        applyNativeTheme();
                        SolarWidget.updateAll(MainActivity.this);
                    }
                });
            }
            boolean datesChanged = s.readingDay != old.readingDay
                    || !java.util.Objects.equals(s.periodStart, old.periodStart)
                    || !java.util.Objects.equals(s.periodEnd, old.periodEnd);
            if (datesChanged) {
                // A new cut-off day needs history from a different start date.
                st.setSemsHistoryAtMs(0);
                st.setSolisHistoryDay("");
                st.setSolisHistoryTryAtMs(0);
            }
            if (datesChanged || s.dueDay != old.dueDay || s.retailRate != old.retailRate
                    || s.exportRate != old.exportRate || s.netMeteringApproved != old.netMeteringApproved
                    || !s.gridSource.equals(old.gridSource)) {
                refresh(); // recalculate the money and billing figures
            } else {
                pushState();
            }
        }

        /** Marks the bill with this due date (yyyy-MM-dd) as paid, or clears it when paid is false. */
        @JavascriptInterface
        public void setPaid(String dueDate, boolean paid) {
            Store st = new Store(MainActivity.this);
            Settings s = st.settings();
            s.paidDueDates.remove(dueDate);
            if (paid) s.paidDueDates.add(dueDate);
            st.saveSettings(s);
            Refresher.recompute(MainActivity.this);
            toast(paid ? "Marked as paid" : "Marked as not paid");
            pushState();
        }

        /** Adds or replaces a meter reading. Returns an error message, or "" when saved. */
        @JavascriptInterface
        public String saveReading(String json) {
            com.solarhub.app.core.MeterLog.Entry e = com.solarhub.app.core.MeterLog.Entry.fromMap(Json.parseObject(json));
            if (e == null) return "Enter the date of the reading.";
            if (e.register == null && e.kwhUsed == null && e.amountPhp == null) return "Enter the meter reading, the kWh used or the bill amount.";
            if (e.date.compareTo(java.time.LocalDate.now().toString()) > 0) return "The reading date can't be in the future.";
            Store st = new Store(MainActivity.this);
            com.solarhub.app.core.MeterLog log = st.meterLog();
            log.put(e);
            st.saveMeterLog(log);
            Refresher.recompute(MainActivity.this);
            pushState();
            return "";
        }

        @JavascriptInterface
        public void deleteReading(String id) {
            Store st = new Store(MainActivity.this);
            com.solarhub.app.core.MeterLog log = st.meterLog();
            log.remove(id);
            st.saveMeterLog(log);
            Refresher.recompute(MainActivity.this);
            toast("Reading deleted");
            pushState();
        }

        /** Opens the system "save as" screen; picking Google Drive there keeps the backup in Drive. */
        @JavascriptInterface
        public void backupToFile() {
            main.post(new Runnable() {
                @Override public void run() {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/json");
                    i.putExtra(Intent.EXTRA_TITLE, BackupIO.FILE_NAME);
                    try {
                        startActivityForResult(i, REQ_BACKUP_CREATE);
                    } catch (Exception e) {
                        toast("This phone has no app for saving files");
                    }
                }
            });
        }

        /** Rewrites the backup file chosen before. */
        @JavascriptInterface
        public void backupNow() {
            String u = new Store(MainActivity.this).backupUri();
            if (u.isEmpty()) { backupToFile(); return; }
            writeBackup(android.net.Uri.parse(u));
        }

        @JavascriptInterface
        public void restoreFromFile() {
            main.post(new Runnable() {
                @Override public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    try {
                        startActivityForResult(i, REQ_RESTORE);
                    } catch (Exception e) {
                        toast("This phone has no app for opening files");
                    }
                }
            });
        }

        @JavascriptInterface
        public void saveSems(String email, String password) {
            new Store(MainActivity.this).saveSems(email, password);
            toast("SEMS+ login saved");
            refresh();
        }

        @JavascriptInterface
        public void saveSolis(String email, String password) {
            new Store(MainActivity.this).saveSolis(email, password);
            toast("SolisCloud login saved");
            pushState();
        }

        @JavascriptInterface
        public void saveSolisApi(String keyId, String secret) {
            new Store(MainActivity.this).saveSolisApi(keyId, secret);
            toast(keyId == null || keyId.trim().isEmpty() ? "API key removed" : "API key saved");
            refresh();
        }

        @JavascriptInterface
        public void openSolisLogin() {
            main.post(new Runnable() {
                @Override public void run() {
                    startActivityForResult(new Intent(MainActivity.this, SolisLoginActivity.class), REQ_SOLIS_LOGIN);
                }
            });
        }

        @JavascriptInterface
        public void signOutSolis() {
            Store st = new Store(MainActivity.this);
            st.setSolisLoginAtMs(0);
            Settings s = st.settings();
            s.solisStationId = null;
            s.solisStationName = null;
            st.saveSettings(s);
            CookieManager.getInstance().removeAllCookies(null);
            toast("Signed out of SolisCloud on this phone");
            pushState();
        }

        @JavascriptInterface
        public String diagnostics() {
            Store st = new Store(MainActivity.this);
            StringBuilder b = new StringBuilder();
            b.append("Solar Hub diagnostics — ")
                    .append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date())).append('\n');
            b.append("Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT)
                    .append("), ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
            String wv = "unknown";
            try {
                android.content.pm.PackageInfo pi = WebView.getCurrentWebViewPackage();
                if (pi != null) wv = pi.packageName + " " + pi.versionName;
            } catch (Exception ignored) { }
            b.append("WebView ").append(wv).append('\n');
            b.append("SolisCloud mode: ").append(st.hasSolisApiKey() ? "API key" : "web sign-in")
                    .append(", signed in: ").append(st.solisLoginAtMs() > 0).append('\n');
            b.append("Last result: ").append(Diag.redact(Json.stringify(st.combined().get("warnings")))).append('\n');
            Map<String, Object> c = st.combined();
            b.append("SolisCloud: ").append(Diag.redact(Json.stringify(c.get("solis")))).append('\n');
            b.append("SEMS+: ").append(Diag.redact(Json.stringify(c.get("sems")))).append('\n');
            b.append("Bill period: ").append(Diag.redact(Json.stringify(c.get("bill")))).append('\n');
            b.append("Last bill: ").append(Diag.redact(Json.stringify(c.get("lastBill")))).append('\n');
            b.append("History kept from: ").append(Json.stringify(c.get("historyFrom")))
                    .append(", readings logged: ").append(st.meterLog().entries.size())
                    .append(", backup file: ").append(st.backupUri().isEmpty() ? "none" : "chosen").append('\n');
            b.append("--- log ---\n");
            for (String line : Diag.snapshot()) b.append(line).append('\n');
            return b.toString();
        }

        @JavascriptInterface
        public void copy(String text) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Solar Hub", text));
            toast("Copied");
        }

        @JavascriptInterface
        public void askNotifications() {
            main.post(new Runnable() {
                @Override public void run() {
                    if (Build.VERSION.SDK_INT >= 33 && !Notifier.allowed(MainActivity.this)) {
                        requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, REQ_NOTIFY);
                    }
                }
            });
        }

        @JavascriptInterface
        public void testAlert() {
            Notifier.show(MainActivity.this, new com.solarhub.app.core.AlertChecker.Alert(
                    "test", "Solar Hub alerts are working", "This is how inverter and grid alerts will look."));
        }
    }

    void toast(final String msg) {
        main.post(new Runnable() {
            @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show(); }
        });
    }
}

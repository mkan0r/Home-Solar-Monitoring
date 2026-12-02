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
    private WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean refreshing;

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
        setContentView(web);
        fitSystemBars(web);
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
            if (resultCode == RESULT_OK) startRefresh("after SolisCloud sign-in");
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
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            version = "?";
        }
        return Json.stringify(Json.map(
                "combined", st.combined(),
                "settings", settings.toMap(),
                "accounts", accounts,
                "notificationsAllowed", Notifier.allowed(this),
                "refreshing", refreshing,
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

    void startRefresh(String reason) {
        refreshing = true;
        pushState();
        Refresher.run(this, reason, new Refresher.Done() {
            @Override public void done(Map<String, Object> combined) {
                refreshing = false;
                pushState();
            }
        });
    }

    // ------------------------------------------------------------------ bridge

    /** Methods the page can call as Android.xxx(). They run on a background thread. */
    class Bridge {
        @JavascriptInterface
        public String getState() { return stateJson(); }

        @JavascriptInterface
        public void refresh() {
            main.post(new Runnable() {
                @Override public void run() { if (!refreshing) startRefresh("app"); }
            });
        }

        @JavascriptInterface
        public void saveSettings(String json) {
            Store st = new Store(MainActivity.this);
            Settings old = st.settings();
            Settings s = Settings.fromMap(Json.parseObject(json));
            s.solisStationId = old.solisStationId;       // chosen at sign-in, not on this form
            s.solisStationName = old.solisStationName;
            s.paidDueDate = old.paidDueDate;             // set with Mark as paid
            s.billTrackingSince = old.billTrackingSince;
            st.saveSettings(s);
            RefreshJobService.schedule(MainActivity.this);
            toast("Settings saved");
            if (s.readingDay != old.readingDay) {
                // A new cut-off day needs history from a different start date.
                st.setSemsHistoryAtMs(0);
                st.setSolisHistoryDay("");
                st.setSolisHistoryTryAtMs(0);
            }
            if (s.readingDay != old.readingDay || s.dueDay != old.dueDay || s.retailRate != old.retailRate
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
            s.paidDueDate = paid ? dueDate : null;
            st.saveSettings(s);
            toast(paid ? "Marked as paid" : "Marked as not paid");
            pushState();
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

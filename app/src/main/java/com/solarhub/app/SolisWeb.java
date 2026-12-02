package com.solarhub.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.solarhub.app.core.Diag;
import com.solarhub.app.core.Json;
import com.solarhub.app.core.SolisParser;
import com.solarhub.app.core.SourceReading;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * SolisCloud through its own website, inside an Android WebView.
 *
 * The portal signs each request with a key hidden in its scripts, and its login has a
 * captcha, so the app does not imitate it. Instead the real page runs in a WebView and a
 * small script copies the answers the page itself receives (plant list, plant snapshot and,
 * when asked for, the month chart used for billing-period history).
 * The sign-in cookie lasts about seven days; after that the user signs in again.
 */
final class SolisWeb {
    static final String PORTAL = "https://www.soliscloud.com";
    static final String LOGIN_URL = PORTAL + "/login";
    static final String LIST_URL = PORTAL + "/overview/plantStation";
    static final String[] PLANT_PAGES = {
            PORTAL + "/overview/plantStation/details/overview/",
            PORTAL + "/station/stationDetails/generalSituation/",
    };
    static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    static final long SESSION_DAYS = 7;

    /** Copies the portal's own answers (and the request body that asked for them) to the app. */
    static final String HOOK_JS = "(function(){"
            + "if(window.__shHooked)return;window.__shHooked=true;"
            + "var K=['/api/station/detailMix','/api/station/list','/api/station/detail','/api/chart/station/month'];"
            + "function want(u){u=String(u||'');for(var i=0;i<K.length;i++){if(u.indexOf(K[i])>=0)return true;}return false;}"
            + "function send(u,t,b){try{if(window.SolarHubBridge){window.SolarHubBridge.onResponse(String(u),String(t),String(b||''));}}catch(e){}}"
            + "var XO=XMLHttpRequest.prototype.open,XS=XMLHttpRequest.prototype.send;"
            + "XMLHttpRequest.prototype.open=function(m,u){this.__shUrl=u;return XO.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.send=function(b){var x=this;if(want(x.__shUrl)){x.addEventListener('load',function(){"
            + "try{var t=(x.responseType===''||x.responseType==='text')?x.responseText:JSON.stringify(x.response);"
            + "send(x.__shUrl,t,typeof b==='string'?b:'');}catch(e){}});}"
            + "return XS.apply(this,arguments);};"
            + "if(window.fetch){var F=window.fetch;window.fetch=function(i,o){var u=(typeof i==='string')?i:(i&&i.url);"
            + "var b=(o&&typeof o.body==='string')?o.body:'';"
            + "var p=F.apply(this,arguments);if(want(u)){p.then(function(r){r.clone().text().then(function(t){send(u,t,b);});}).catch(function(){});}"
            + "return p;};}"
            + "})();";

    /** Presses the "Month" view of the plant's energy chart, so the page loads its daily figures. */
    static final String CLICK_MONTH_JS = "(function(){var n=0;"
            + "var els=Array.prototype.slice.call(document.querySelectorAll('button,span,div,li,a,label,p'));"
            + "for(var i=0;i<els.length&&n<4;i++){var e=els[i];var t=(e.textContent||'').trim();"
            + "if((t==='Month'||t==='月')&&e.children.length===0){try{e.click();n++;}catch(x){}}}"
            + "return n;})()";

    /** Steps the chart back one month (the left arrow of the chart's date picker). */
    static final String CLICK_PREVIOUS_JS = "(function(){"
            + "var b=document.querySelectorAll('.gl-new-date-picker .change-date-btn');"
            + "if(b.length){b[0].click();return 'prev';}return 'none';})()";

    /** Fills the e-mail and password boxes on the login page (the user still solves the captcha). */
    static String autofillJs(String email, String password) {
        return "(function(){var tries=0;function go(){tries++;"
                + "var pw=document.querySelector('input[type=password]');"
                + "var ins=Array.prototype.slice.call(document.querySelectorAll('input')).filter(function(i){"
                + "return (i.type==='text'||i.type==='email'||i.type==='tel')&&i.offsetParent!==null;});"
                + "if(!pw||!ins.length){if(tries<30)setTimeout(go,700);return;}"
                + "function put(el,v){if(!v||el.value)return;var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');"
                + "d.set.call(el,v);el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}"
                + "put(ins[0]," + Json.stringify(email == null ? "" : email) + ");"
                + "put(pw," + Json.stringify(password == null ? "" : password) + ");}go();})();";
    }

    interface Listener {
        /** A plant list arrived: [id, name] pairs. */
        void onStations(List<String[]> stations);
        /** A plant snapshot arrived. */
        void onSnapshot(SourceReading reading);
        /** A month of daily figures arrived: date -> [solar, bought, sent out] kWh. */
        void onMonthChart(Map<String, Double[]> days);
        /** The portal sent the page to its login screen. */
        void onLoginPage();
    }

    /** Listener with empty defaults. */
    static class BaseListener implements Listener {
        @Override public void onStations(List<String[]> stations) { }
        @Override public void onSnapshot(SourceReading reading) { }
        @Override public void onMonthChart(Map<String, Double[]> days) { }
        @Override public void onLoginPage() { }
    }

    private static boolean hookSupported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
    }

    /** Prepares a WebView to run the portal and report what it receives. Main thread only. */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    static void setUp(final WebView w, final Listener listener, final WebViewClient extraClient) {
        final Handler main = new Handler(Looper.getMainLooper());
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUserAgentString(DESKTOP_UA);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);

        w.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onResponse(final String url, final String body, final String requestBody) {
                main.post(new Runnable() {
                    @Override public void run() { handle(url, body, requestBody, listener); }
                });
            }
        }, "SolarHubBridge");

        if (hookSupported()) {
            WebViewCompat.addDocumentStartJavaScript(w, HOOK_JS, Collections.singleton(PORTAL));
        } else {
            Diag.log("Solis", "WebView too old for document-start scripts; using late hook");
        }

        w.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (!hookSupported()) view.evaluateJavascript(HOOK_JS, null);
                if (extraClient != null) extraClient.onPageStarted(view, url, favicon);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!hookSupported()) view.evaluateJavascript(HOOK_JS, null);
                if (extraClient != null) extraClient.onPageFinished(view, url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                if (url != null && url.startsWith(PORTAL) && url.contains("/login")) listener.onLoginPage();
            }
        });
    }

    static void handle(String url, String body, String requestBody, Listener listener) {
        Map<String, Object> resp = Json.parseObject(body);
        if (url.contains("/api/station/list")) {
            List<String[]> st = SolisParser.stations(resp);
            Diag.log("Solis", "plant list received: " + st.size() + " plant(s)");
            if (!st.isEmpty()) listener.onStations(st);
        } else if (url.contains("/api/chart/station/month")) {
            String month = Json.str(Json.parseObject(requestBody), "month");
            Map<String, Double[]> days = SolisParser.monthChart(resp, month);
            Diag.log("Solis", "month chart " + month + ": " + days.size() + " day(s)"
                    + (days.isEmpty() ? " " + Diag.preview(body) : ""));
            if (!days.isEmpty()) listener.onMonthChart(days);
        } else if (url.contains("/api/station/detail")) {
            if (Json.obj(resp, "data") == null) {
                Diag.log("Solis", "plant detail without data: " + Diag.preview(body));
                return;
            }
            SourceReading r = SolisParser.parse(resp);
            Diag.log("Solis", "plant snapshot: power " + r.pvW + " W, grid " + r.gridW + " W, today " + r.pvTodayKwh + " kWh");
            listener.onSnapshot(r);
        }
    }

    // ------------------------------------------------------------------ background fetch

    static class Result {
        SourceReading reading;
        /** date -> [solar, bought, sent out] kWh from the month chart, if it was read */
        final Map<String, Double[]> days = new TreeMap<>();
    }

    interface Callback { void done(Result r); }

    private static SourceReading failure(String msg, boolean login) {
        return SourceReading.failed(SourceReading.SOLIS, "SolisCloud", msg, login);
    }

    /**
     * Opens the plant page in an off-screen WebView and waits for the portal's own snapshot.
     * With {@code wantHistory}, it then also opens the chart's month view (this month and the
     * one before) to collect daily figures. Must be called on the main thread.
     */
    static void fetch(Context ctx, final String stationId, final boolean wantHistory, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        final WebView w = new WebView(ctx.getApplicationContext());
        // Give the off-screen page a desktop-sized viewport so it lays out like the website.
        w.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1800, View.MeasureSpec.EXACTLY));
        w.layout(0, 0, 1280, 1800);

        final Result result = new Result();
        final boolean[] finished = { false };
        final int[] pageIndex = { 0 };
        final int[] charts = { 0 };
        final long started = System.currentTimeMillis();
        final Runnable[] timeout = new Runnable[1];

        final Runnable finish = new Runnable() {
            @Override public void run() {
                if (finished[0]) return;
                finished[0] = true;
                main.removeCallbacksAndMessages(null);
                try {
                    w.stopLoading();
                    w.destroy();
                } catch (Exception ignored) { }
                CookieManager.getInstance().flush();
                cb.done(result);
            }
        };

        timeout[0] = new Runnable() {
            @Override public void run() {
                if (finished[0]) return;
                if (result.reading != null) { finish.run(); return; } // history wait ran out; keep the snapshot
                if (stationId != null && pageIndex[0] + 1 < PLANT_PAGES.length) {
                    pageIndex[0]++;
                    Diag.log("Solis", "no figures yet, trying the older plant page address");
                    w.loadUrl(PLANT_PAGES[pageIndex[0]] + stationId);
                    main.postDelayed(this, 30_000);
                } else {
                    result.reading = failure("SolisCloud's page sent no figures (it may have changed; see Diagnostics)", false);
                    finish.run();
                }
            }
        };

        setUp(w, new BaseListener() {
            @Override public void onStations(List<String[]> stations) {
                if (stationId == null && !finished[0] && result.reading == null) {
                    Diag.log("Solis", "opening first plant");
                    w.loadUrl(PLANT_PAGES[0] + stations.get(0)[0]);
                }
            }

            @Override public void onSnapshot(SourceReading r) {
                if (finished[0] || result.reading != null) return;
                Diag.log("Solis", "snapshot after " + (System.currentTimeMillis() - started) / 1000 + " s");
                result.reading = r;
                if (!wantHistory) { finish.run(); return; }
                // Ask the chart for this month's daily figures; give up after 12 s.
                main.removeCallbacks(timeout[0]);
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (finished[0]) return;
                        w.evaluateJavascript(CLICK_MONTH_JS, null);
                    }
                }, 2_000);
                main.postDelayed(timeout[0], 14_000);
            }

            @Override public void onMonthChart(Map<String, Double[]> days) {
                if (finished[0]) return;
                result.days.putAll(days);
                charts[0]++;
                main.removeCallbacks(timeout[0]);
                if (charts[0] == 1) {
                    // and the month before, for the start of the billing period
                    w.evaluateJavascript(CLICK_PREVIOUS_JS, null);
                    main.postDelayed(timeout[0], 10_000);
                } else {
                    finish.run();
                }
            }

            @Override public void onLoginPage() {
                // The portal redirects to /login a few seconds after an expired session is noticed.
                if (result.reading == null) {
                    result.reading = failure("SolisCloud sign-in has expired — sign in again in Settings", true);
                }
                finish.run();
            }
        }, null);

        main.postDelayed(timeout[0], 35_000);
        w.loadUrl(stationId == null ? LIST_URL : PLANT_PAGES[0] + stationId);
    }
}

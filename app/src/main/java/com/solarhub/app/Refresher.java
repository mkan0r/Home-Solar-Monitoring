package com.solarhub.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.solarhub.app.core.AlertChecker;
import com.solarhub.app.core.Combiner;
import com.solarhub.app.core.Diag;
import com.solarhub.app.core.Http;
import com.solarhub.app.core.Json;
import com.solarhub.app.core.SemsPlusClient;
import com.solarhub.app.core.Settings;
import com.solarhub.app.core.SolisApiClient;
import com.solarhub.app.core.SourceReading;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One refresh: read SEMS+ (background thread) and SolisCloud (WebView on the main thread,
 * or the API if a key was entered) side by side, combine, save, update the widget and
 * raise any alerts. Callers on any thread; the callback runs on the main thread.
 */
final class Refresher {
    interface Done { void done(Map<String, Object> combined); }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean running = false;
    private static final List<Done> waiting = new ArrayList<>();

    private Refresher() { }

    static void run(final Context context, final String reason, final Done cb) {
        MAIN.post(new Runnable() {
            @Override public void run() { start(context.getApplicationContext(), reason, cb); }
        });
    }

    private static void start(final Context ctx, String reason, Done cb) {
        if (cb != null) waiting.add(cb);
        if (running) return;
        running = true;
        final Store store = new Store(ctx);
        store.loadDiag();
        Diag.log("App", "refresh (" + reason + ")");
        final Settings settings = store.settings();
        final SourceReading[] results = new SourceReading[2]; // 0 = Solis, 1 = SEMS+
        final int[] pending = { 2 };

        final Runnable finishOne = new Runnable() {
            @Override public void run() {
                if (--pending[0] > 0) return;
                complete(ctx, store, settings, results[0], results[1]);
            }
        };

        // ---- SEMS+
        POOL.execute(new Runnable() {
            @Override public void run() {
                SourceReading r;
                String email = store.semsEmail();
                String pwd = store.semsPassword();
                if (email.isEmpty() || pwd == null) {
                    r = SourceReading.failed(SourceReading.SEMS, "SEMS+", "Not set up yet — add your SEMS+ login in Settings", false);
                } else {
                    SemsPlusClient c = new SemsPlusClient(new Http(), null, store.semsState());
                    r = c.fetch(email, pwd);
                    store.saveSemsState(c.state);
                }
                results[1] = r;
                MAIN.post(finishOne);
            }
        });

        // ---- SolisCloud
        if (store.hasSolisApiKey()) {
            final String keyId = store.solisKeyId();
            final String secret = store.solisKeySecret();
            POOL.execute(new Runnable() {
                @Override public void run() {
                    results[0] = new SolisApiClient(new Http(), null, keyId, secret).fetch(settings.solisStationId);
                    MAIN.post(finishOne);
                }
            });
        } else if (store.solisLoginAtMs() == 0) {
            results[0] = SourceReading.failed(SourceReading.SOLIS, "SolisCloud",
                    "Not set up yet — tap \"Sign in to SolisCloud\" in Settings", false);
            MAIN.post(finishOne);
        } else {
            try {
                SolisWeb.fetch(ctx, settings.solisStationId, new SolisWeb.Callback() {
                    @Override public void done(SourceReading r) {
                        results[0] = r;
                        finishOne.run();
                    }
                });
            } catch (Throwable t) {
                Diag.log("Solis", "could not start the background page: " + t);
                results[0] = SourceReading.failed(SourceReading.SOLIS, "SolisCloud",
                        "Could not open SolisCloud in the background (" + t.getClass().getSimpleName() + ")", false);
                MAIN.post(finishOne);
            }
        }
    }

    private static void complete(Context ctx, Store store, Settings settings, SourceReading solis, SourceReading sems) {
        long now = System.currentTimeMillis();
        Map<String, Object> previous = store.combined();
        // Keep the last good reading of a portal that failed this time, so the screen is not blank.
        solis = keepLastGood(solis, Json.obj(previous, "solis"));
        sems = keepLastGood(sems, Json.obj(previous, "sems"));

        Map<String, Object> combined = Combiner.combine(solis, sems, settings, now);
        store.saveCombined(combined);

        try {
            Map<String, Object> alertState = store.alertState();
            List<AlertChecker.Alert> alerts = AlertChecker.check(solis, sems, combined, settings, alertState, now);
            store.saveAlertState(alertState);
            for (AlertChecker.Alert a : alerts) Notifier.show(ctx, a);
        } catch (Exception e) {
            Diag.log("App", "alert check failed: " + e);
        }
        SolarWidget.updateAll(ctx);
        Diag.log("App", "refresh done");
        store.saveDiag();

        running = false;
        List<Done> cbs = new ArrayList<>(waiting);
        waiting.clear();
        for (Done d : cbs) {
            try { d.done(combined); } catch (Exception ignored) { }
        }
    }

    /**
     * If a portal failed this round but answered within the last two hours, show its last
     * figures (marked with the error) rather than nothing.
     */
    private static SourceReading keepLastGood(SourceReading now, Map<String, Object> prev) {
        if (now == null || now.ok || prev == null) return now;
        SourceReading old = SourceReading.fromMap(prev);
        if (old == null || !old.ok) return now;
        if (System.currentTimeMillis() - old.fetchedAtMs > 2 * 3600_000L) return now;
        old.error = now.error + " — showing figures from " + ((System.currentTimeMillis() - old.fetchedAtMs) / 60_000L) + " min ago";
        old.needsLogin = now.needsLogin;
        return old;
    }
}

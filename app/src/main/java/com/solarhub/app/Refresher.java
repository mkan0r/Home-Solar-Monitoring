package com.solarhub.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.solarhub.app.core.AlertChecker;
import com.solarhub.app.core.Billing;
import com.solarhub.app.core.BillingCycle;
import com.solarhub.app.core.Combiner;
import com.solarhub.app.core.Diag;
import com.solarhub.app.core.Http;
import com.solarhub.app.core.Json;
import com.solarhub.app.core.Ledger;
import com.solarhub.app.core.LedgerUpdater;
import com.solarhub.app.core.MeterLog;
import com.solarhub.app.core.Outage;
import com.solarhub.app.core.SemsPlusClient;
import com.solarhub.app.core.Settings;
import com.solarhub.app.core.SolisApiClient;
import com.solarhub.app.core.SourceReading;
import com.solarhub.app.core.Sun;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One refresh: read SEMS+ (background thread) and SolisCloud (WebView on the main thread,
 * or the API if a key was entered) side by side, keep the day-by-day history (and slowly
 * fill in up to three years of SEMS+ history), combine, add the billing figures, save,
 * update the widget, raise alerts and bill reminders, and keep the backup file current.
 * Callers on any thread; the callback runs on the main thread.
 */
final class Refresher {
    interface Done { void done(Map<String, Object> combined); }

    static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long SEMS_HISTORY_EVERY_MS = 6L * 3600_000L;
    private static final long SOLIS_HISTORY_RETRY_MS = 3L * 3600_000L;
    private static final int HISTORY_YEARS_DAYS = 3 * 365;
    private static boolean running = false;
    private static final List<Done> waiting = new ArrayList<>();

    private Refresher() { }

    /** What one round brought back. */
    private static class Round {
        SourceReading solis, sems;
        Map<String, Map<String, Double>> semsHistory;     // recent window
        Map<String, Map<String, Double>> semsOlder;       // one older month, for the 3-year history
        LocalDate olderFrom;
        Map<String, Double[]> solisDays;
    }

    static void run(final Context context, final String reason, final Done cb) {
        run(context, reason, false, cb);
    }

    /** @param force fetch everything now, even SolisCloud during its night-time pause (pull to refresh) */
    static void run(final Context context, final String reason, final boolean force, final Done cb) {
        MAIN.post(new Runnable() {
            @Override public void run() { start(context.getApplicationContext(), reason, force, cb); }
        });
    }

    private static void start(final Context ctx, String reason, boolean force, Done cb) {
        if (cb != null) waiting.add(cb);
        if (running) return;
        running = true;
        final Store store = new Store(ctx);
        store.loadDiag();
        Diag.log("App", "refresh (" + reason + ")");
        final Settings settings = store.settings();
        final LocalDate today = LocalDate.now();
        final BillingCycle cycle = BillingCycle.from(settings, store.meterLog(), today);
        final Round round = new Round();
        final int[] pending = { 2 };

        final Runnable finishOne = new Runnable() {
            @Override public void run() {
                if (--pending[0] > 0) return;
                complete(ctx, store, round);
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
                    if (r.ok) {
                        if (System.currentTimeMillis() - store.semsHistoryAtMs() > SEMS_HISTORY_EVERY_MS) {
                            round.semsHistory = c.history(email, pwd, cycle.prevStart, today);
                        } else {
                            // One older month per refresh until three years are covered.
                            String fromStr = store.semsHistoryFrom();
                            LocalDate target = today.minusDays(HISTORY_YEARS_DAYS);
                            if (!fromStr.isEmpty() && store.semsBackfillEmpty() < 2) {
                                LocalDate from = LocalDate.parse(fromStr);
                                if (from.isAfter(target)) {
                                    LocalDate end = from.minusDays(1);
                                    LocalDate start = end.minusDays(30).isBefore(target) ? target : end.minusDays(30);
                                    round.semsOlder = c.history(email, pwd, start, end);
                                    round.olderFrom = start;
                                }
                            }
                        }
                    }
                    store.saveSemsState(c.state);
                }
                round.sems = r;
                MAIN.post(finishOne);
            }
        });

        // ---- SolisCloud
        // At night the inverter is asleep: after one last check 45 min past sunset, reuse that
        // reading until morning instead of loading the portal every time.
        long now = System.currentTimeMillis();
        long pauseStart = Sun.pauseStartMs(now);
        SourceReading carried = null;
        if (!force && pauseStart >= 0 && store.solisFetchedAtMs() >= pauseStart) {
            carried = SourceReading.carriedOver(Json.obj(store.combined(), "solis"), now, ZoneId.systemDefault());
        }
        if (carried != null) {
            Diag.log("Solis", "paused for the night; reusing the reading from after sunset");
            round.solis = carried;
            MAIN.post(finishOne);
        } else if (store.hasSolisApiKey()) {
            final String keyId = store.solisKeyId();
            final String secret = store.solisKeySecret();
            POOL.execute(new Runnable() {
                @Override public void run() {
                    round.solis = new SolisApiClient(new Http(), null, keyId, secret).fetch(settings.solisStationId);
                    MAIN.post(finishOne);
                }
            });
        } else if (store.solisLoginAtMs() == 0) {
            round.solis = SourceReading.failed(SourceReading.SOLIS, "SolisCloud",
                    "Not set up yet — tap \"Sign in to SolisCloud\" in Settings", false);
            MAIN.post(finishOne);
        } else {
            boolean wantHistory = !today.toString().equals(store.solisHistoryDay())
                    && System.currentTimeMillis() - store.solisHistoryTryAtMs() > SOLIS_HISTORY_RETRY_MS;
            if (wantHistory) store.setSolisHistoryTryAtMs(System.currentTimeMillis());
            try {
                SolisWeb.fetch(ctx, settings.solisStationId, wantHistory, new SolisWeb.Callback() {
                    @Override public void done(SolisWeb.Result r) {
                        round.solis = r.reading;
                        if (!r.days.isEmpty()) round.solisDays = r.days;
                        finishOne.run();
                    }
                });
            } catch (Throwable t) {
                Diag.log("Solis", "could not start the background page: " + t);
                round.solis = SourceReading.failed(SourceReading.SOLIS, "SolisCloud",
                        "Could not open SolisCloud in the background (" + t.getClass().getSimpleName() + ")", false);
                MAIN.post(finishOne);
            }
        }
    }

    private static void complete(final Context ctx, Store store, Round round) {
        long now = System.currentTimeMillis();
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime local = LocalDateTime.now(zone);
        LocalDate today = local.toLocalDate();
        Settings settings = store.settings(); // re-read: the user may have changed something meanwhile

        if (round.solis != null && round.solis.ok && !round.solis.paused) store.setSolisFetchedAtMs(now);

        // ---- possible power outage, judged from SEMS+ (its meter reports day and night)
        Map<String, Object> outageState = store.outageState();
        List<Object> outageLog = store.outageLog();
        List<AlertChecker.Alert> outageAlerts = Outage.update(outageState, outageLog, round.sems, settings, now, zone);
        store.saveOutageState(outageState);
        store.saveOutageLog(outageLog);
        boolean outageOpen = Outage.isOpen(outageState);

        // ---- day-by-day history
        Ledger ledger = store.ledger();
        LedgerUpdater.recordReading(ledger, round.solis, now, zone);
        LedgerUpdater.recordReading(ledger, round.sems, now, zone);
        if (round.semsHistory != null) {
            boolean pvOk = LedgerUpdater.applySemsHistory(ledger, round.semsHistory, round.sems, today);
            if (LedgerUpdater.hasData(round.semsHistory)) {
                store.setSemsPvTrusted(pvOk);
                BillingCycle c = BillingCycle.from(settings, store.meterLog(), today);
                String from = store.semsHistoryFrom();
                if (from.isEmpty() || c.prevStart.toString().compareTo(from) < 0) store.setSemsHistoryFrom(c.prevStart.toString());
            }
            // Retry within the hour when the history failed or its solar series could not be checked yet.
            store.setSemsHistoryAtMs(pvOk ? now : now - 5L * 3600_000L);
        }
        if (round.semsOlder != null) {
            Boolean trusted = store.semsPvTrusted();
            LedgerUpdater.applySemsHistory(ledger, round.semsOlder, round.sems, today, trusted != null && trusted);
            boolean data = LedgerUpdater.hasData(round.semsOlder);
            store.setSemsBackfillEmpty(data ? 0 : store.semsBackfillEmpty() + 1);
            store.setSemsHistoryFrom(round.olderFrom.toString());
            Diag.log("SEMS+", "older history from " + round.olderFrom + (data ? "" : " (no figures)"));
        }
        if (round.solisDays != null) {
            boolean meter = round.solis != null && round.solis.ok && round.solis.hasMeter();
            int n = LedgerUpdater.applySolisHistory(ledger, round.solisDays, meter, today);
            Diag.log("Solis", "stored " + n + " day(s) of history");
            if (n > 0) store.setSolisHistoryDay(today.toString());
        }
        ledger.prune(today);
        store.saveLedger(ledger);

        if (settings.billTrackingSince == null) {
            settings.billTrackingSince = today.toString();
            store.saveSettings(settings);
        }

        // Keep the last good reading of a portal that failed this time, so the screen is not blank.
        Map<String, Object> previous = store.combined();
        SourceReading solis = keepLastGood(round.solis, Json.obj(previous, "solis"));
        SourceReading sems = keepLastGood(round.sems, Json.obj(previous, "sems"));

        Map<String, Object> combined = Combiner.combine(solis, sems, settings, now);
        MeterLog log = store.meterLog();
        addBilling(store, combined, ledger, settings, log, today);
        store.saveCombined(combined);

        try {
            Map<String, Object> alertState = store.alertState();
            List<AlertChecker.Alert> alerts = AlertChecker.check(solis, sems, combined, settings, alertState, now, outageOpen);
            alerts.addAll(0, outageAlerts);
            alerts.addAll(Billing.reminders(settings, log, combined, alertState, today, local.getHour()));
            store.saveAlertState(alertState);
            for (AlertChecker.Alert a : alerts) Notifier.show(ctx, a);
        } catch (Exception e) {
            Diag.log("App", "alert check failed: " + e);
        }
        SolarWidget.updateAll(ctx);
        Diag.log("App", "refresh done");
        store.saveDiag();
        POOL.execute(new Runnable() {
            @Override public void run() { BackupIO.autoBackupIfDue(ctx); }
        });

        running = false;
        List<Done> cbs = new ArrayList<>(waiting);
        waiting.clear();
        for (Done d : cbs) {
            try { d.done(combined); } catch (Exception ignored) { }
        }
    }

    private static void addBilling(Store store, Map<String, Object> combined, Ledger ledger, Settings settings,
                                   MeterLog log, LocalDate today) {
        List<String> sources = new ArrayList<>();
        if (store.solisLoginAtMs() > 0 || store.hasSolisApiKey()) sources.add(SourceReading.SOLIS);
        if (!store.semsEmail().isEmpty()) sources.add(SourceReading.SEMS);
        try {
            Billing.addTo(combined, ledger, settings, log, Json.str(Json.obj(combined, "live"), "meter"), sources, today);
        } catch (Exception e) {
            Diag.log("App", "billing figures failed: " + e);
        }
        try {
            ZoneId zone = ZoneId.systemDefault();
            Map<String, Object> outageState = store.outageState();
            Outage.annotate(combined, outageState, store.outageLog(), BillingCycle.from(settings, log, today),
                    today, System.currentTimeMillis(), zone);
            if (Outage.isOpen(outageState)) {
                Double since = Json.num(outageState, "sinceMs");
                Object w = combined.get("warnings");
                if (w instanceof List && since != null) {
                    @SuppressWarnings("unchecked") List<Object> wl = (List<Object>) w;
                    wl.add(0, "Possible power outage or home internet down: SEMS+ has had nothing new from your house since "
                            + new java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(new java.util.Date(since.longValue()))
                            + ". The figures shown are from then.");
                }
            }
        } catch (Exception e) {
            Diag.log("App", "outage figures failed: " + e);
        }
    }

    /**
     * Re-works the billing figures from what is stored, without contacting the portals
     * (after a reading is logged, a bill is marked paid, dates change or a backup is restored).
     * It only reads and writes local storage.
     */
    static void recompute(Context ctx) {
        Store store = new Store(ctx);
        Map<String, Object> combined = store.combined();
        if (combined.isEmpty()) return;
        addBilling(store, combined, store.ledger(), store.settings(), store.meterLog(), LocalDate.now());
        store.saveCombined(combined);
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

package com.solarhub.app.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeSet;

/** Feeds the day-by-day ledger from refreshes and from the portals' history. */
public final class LedgerUpdater {
    private LedgerUpdater() { }

    /**
     * Records a fresh reading's "today" totals. Skipped in the first half hour after midnight,
     * when a portal may still be showing yesterday's totals, and for readings whose own
     * timestamp is from another day.
     */
    public static void recordReading(Ledger l, SourceReading r, long nowMs, ZoneId zone) {
        if (r == null || !r.ok || r.error != null) return;
        LocalDateTime now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone);
        if (now.getHour() == 0 && now.getMinute() < 30) return;
        LocalDate today = now.toLocalDate();
        if (r.dataTimeMs > 0) {
            LocalDate dataDay = LocalDateTime.ofInstant(Instant.ofEpochMilli(r.dataTimeMs), zone).toLocalDate();
            if (!dataDay.equals(today)) return;
        }
        boolean meter = r.hasMeter();
        l.recordRunning(r.source, today.toString(), r.pvTodayKwh,
                meter ? r.importTodayKwh : null, meter ? r.exportTodayKwh : null);
    }

    /**
     * Stores SEMS+ daily history for finished days. The solar series is only used when it
     * agrees with the inverter's own counters (so third-party panels SEMS+ may know about are
     * never counted twice). Returns true when the solar series was used.
     */
    public static boolean applySemsHistory(Ledger l, Map<String, Map<String, Double>> h, SourceReading r, LocalDate today) {
        return applySemsHistory(l, h, r, today, null);
    }

    /** True when a history answer holds any non-zero figure (zero everywhere = before the station existed). */
    public static boolean hasData(Map<String, Map<String, Double>> h) {
        if (h == null) return false;
        for (Map<String, Double> series : h.values()) for (Double v : series.values()) if (v != null && v > 0) return true;
        return false;
    }

    /**
     * @param pvTrusted when not null, skips the check against today's counters and uses this
     *                  answer (for older months, using the result of the last check)
     */
    public static boolean applySemsHistory(Ledger l, Map<String, Map<String, Double>> h, SourceReading r, LocalDate today,
                                           Boolean pvTrusted) {
        if (h == null || h.isEmpty()) return false;
        Map<String, Double> pv = h.get("proSystemTotalStats");
        Map<String, Double> imp = h.get("proPurchaseStats");
        Map<String, Double> exp = h.get("proGridStats");
        boolean pvOk = pvTrusted != null && pvTrusted;
        if (pvTrusted == null && pv != null && r != null && r.ok) {
            String monthStart = today.withDayOfMonth(1).toString();
            double sum = 0;
            for (Map.Entry<String, Double> e : pv.entrySet()) {
                if (e.getKey().compareTo(monthStart) >= 0 && e.getKey().compareTo(today.toString()) <= 0) sum += e.getValue();
            }
            if (r.pvMonthKwh != null && r.pvMonthKwh >= 2 && Math.abs(sum - r.pvMonthKwh) <= 0.1 * r.pvMonthKwh) {
                pvOk = true;
            } else {
                Double t = pv.get(today.toString());
                if (t != null && r.pvTodayKwh != null && r.pvTodayKwh >= 2
                        && Math.abs(t - r.pvTodayKwh) <= Math.max(0.3, 0.1 * r.pvTodayKwh)) pvOk = true;
            }
            Diag.log("SEMS+", "history solar check: month " + Combiner.round(sum, 1) + " vs counter "
                    + r.pvMonthKwh + " -> " + (pvOk ? "used" : "not used"));
        }
        boolean meter = r != null && r.hasMeter();
        TreeSet<String> dates = new TreeSet<>();
        if (pv != null) dates.addAll(pv.keySet());
        if (imp != null) dates.addAll(imp.keySet());
        if (exp != null) dates.addAll(exp.keySet());
        for (String d : dates) {
            if (d.compareTo(today.toString()) >= 0) continue; // today is still running
            l.putHistory(SourceReading.SEMS, d,
                    pvOk && pv != null ? pv.get(d) : null,
                    meter && imp != null ? imp.get(d) : null,
                    meter && exp != null ? exp.get(d) : null);
        }
        return pvOk;
    }

    /** Stores SolisCloud month-chart days (finished days only). Returns how many were stored. */
    public static int applySolisHistory(Ledger l, Map<String, Double[]> days, boolean hasMeter, LocalDate today) {
        if (days == null) return 0;
        int n = 0;
        for (Map.Entry<String, Double[]> e : days.entrySet()) {
            if (e.getKey().compareTo(today.toString()) >= 0) continue;
            Double[] v = e.getValue();
            l.putHistory(SourceReading.SOLIS, e.getKey(), v[0], hasMeter ? v[1] : null, hasMeter ? v[2] : null);
            n++;
        }
        return n;
    }
}

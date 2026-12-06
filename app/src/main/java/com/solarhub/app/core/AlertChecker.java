package com.solarhub.app.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides which notifications to show after a refresh. Pure logic, so it can be tested
 * without a phone. Each alert fires once when a problem starts, and again only after it
 * has cleared (or, for high grid draw, after a one-hour cool-down).
 */
public final class AlertChecker {
    private AlertChecker() { }

    public static class Alert {
        public final String key;
        public final String title;
        public final String text;
        public Alert(String key, String title, String text) { this.key = key; this.title = title; this.text = text; }
    }

    static final long HIGH_GRID_COOLDOWN_MS = 60L * 60_000L;
    static final long LOGIN_REPEAT_MS = 12L * 3600_000L;

    /** Inverters sleep from around sunset to sunrise, so silence is only a problem in between. */
    static boolean daytime(long nowMs) {
        return Sun.productiveHours(nowMs);
    }

    /**
     * @param state alert memory, updated in place (key -> time it fired, ms)
     */
    public static List<Alert> check(SourceReading solis, SourceReading sems, Map<String, Object> combined,
                                    Settings s, Map<String, Object> state, long nowMs) {
        return check(solis, sems, combined, s, state, nowMs, false);
    }

    /** @param outageOpen while a possible outage is open, inverter-offline alerts are held back */
    public static List<Alert> check(SourceReading solis, SourceReading sems, Map<String, Object> combined,
                                    Settings s, Map<String, Object> state, long nowMs, boolean outageOpen) {
        List<Alert> out = new ArrayList<>();
        if (state == null) state = new LinkedHashMap<>();

        for (SourceReading r : new SourceReading[] { solis, sems }) {
            if (r == null) continue;
            String offKey = "offline_" + r.source;
            String loginKey = "login_" + r.source;

            // sign-in needed
            if (r.needsLogin) {
                Double last = Json.num(state, loginKey);
                if (last == null || nowMs - last > LOGIN_REPEAT_MS) {
                    out.add(new Alert(loginKey, r.label + " needs you to sign in",
                            "Open Solar Hub > Settings and sign in to " + r.label + " again so readings keep coming."));
                    state.put(loginKey, (double) nowMs);
                }
            } else if (r.ok) {
                state.remove(loginKey);
            }

            // inverter offline (only judged on a fresh answer from the portal)
            if (!r.ok || r.error != null || r.paused || outageOpen) continue;
            boolean stale = r.dataTimeMs > 0 && nowMs - r.dataTimeMs > s.staleMinutes * 60_000L;
            boolean offline = "offline".equals(r.status) || "alarm".equals(r.status) || stale;
            if (s.alertOffline && offline && daytime(nowMs)) {
                if (!state.containsKey(offKey)) {
                    String why = "alarm".equals(r.status) ? "is reporting an alarm"
                            : stale ? "has not sent a reading for " + ((nowMs - r.dataTimeMs) / 60_000L) + " minutes"
                            : "is offline";
                    String name = SourceReading.SOLIS.equals(r.source) ? "Solis inverter" : "GoodWe inverter";
                    out.add(new Alert(offKey, name + " " + (stale ? "stopped reporting" : "needs attention"),
                            "Your " + name + " " + why + " (" + r.label + ")."));
                    state.put(offKey, (double) nowMs);
                }
            } else if (!offline) {
                state.remove(offKey);
            }
        }

        // high grid draw
        Map<String, Object> live = Json.obj(combined, "live");
        Double importW = Json.num(live, "importW");
        double limitW = s.highGridKw * 1000.0;
        if (s.alertHighGrid && importW != null) {
            Double last = Json.num(state, "high_grid");
            if (importW > limitW) {
                if (last == null || nowMs - last > HIGH_GRID_COOLDOWN_MS) {
                    out.add(new Alert("high_grid", "High grid draw: " + String.format(java.util.Locale.US, "%.1f kW", importW / 1000),
                            String.format(java.util.Locale.US,
                                    "The house is pulling %.1f kW from PELCO II (your alert level is %.1f kW). That is about ₱%.0f per hour.",
                                    importW / 1000, s.highGridKw, importW / 1000 * s.retailRate)));
                    state.put("high_grid", (double) nowMs);
                }
            } else if (importW < limitW * 0.8) {
                state.remove("high_grid");
            }
        }
        return out;
    }
}

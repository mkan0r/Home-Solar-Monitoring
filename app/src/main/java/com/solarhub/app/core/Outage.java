package com.solarhub.app.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Possible power outages, judged from SEMS+. The GoodWe meter and data logger report day and
 * night, so when SEMS+ itself answers but has had nothing new from the house for a while, the
 * house has most likely lost power (the inverters and their WiFi shut down with the grid) or
 * lost its internet connection. The two cannot be told apart from the portal alone.
 */
public final class Outage {
    /** No new SEMS+ reading for this long while the portal answers = possible outage. */
    public static final long SILENT_MS = 20L * 60_000L;
    static final int KEEP = 300;

    private Outage() { }

    public static boolean isOpen(Map<String, Object> state) {
        return state != null && Boolean.TRUE.equals(state.get("open"));
    }

    static String clock(long ms, ZoneId zone) {
        return Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
                .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.US));
    }

    public static String duration(long ms) {
        long min = Math.max(1, Math.round(ms / 60_000.0));
        if (min < 60) return min + " min";
        long h = min / 60, m = min % 60;
        return h + " h" + (m == 0 ? "" : " " + m + " min");
    }

    /**
     * Updates the outage state after a refresh and returns any notification to show.
     * @param state kept between refreshes: open (boolean) and sinceMs (last reading before the silence)
     * @param log   finished interruptions, oldest first: {startMs, endMs}
     */
    public static List<AlertChecker.Alert> update(Map<String, Object> state, List<Object> log, SourceReading sems,
                                                  Settings s, long nowMs, ZoneId zone) {
        List<AlertChecker.Alert> out = new ArrayList<>();
        // Only a fresh answer from SEMS+ tells us anything; if the portal (or the phone's own
        // connection) failed, the house's state is unknown.
        if (sems == null || !sems.ok || sems.error != null || sems.dataTimeMs <= 0) return out;
        long silent = nowMs - sems.dataTimeMs;
        boolean open = isOpen(state);
        if (!open && silent >= SILENT_MS) {
            state.put("open", true);
            state.put("sinceMs", (double) sems.dataTimeMs);
            if (s.alertOutage) {
                out.add(new AlertChecker.Alert("outage", "Possible power outage or home internet down",
                        "SEMS+ last heard from your house at " + clock(sems.dataTimeMs, zone) + " ("
                                + duration(silent) + " ago). If the power is out, the inverters are off too; "
                                + "if only the internet is down, they are still working. You'll get a message when readings come back."));
            }
        } else if (open && silent < SILENT_MS) {
            Double since = Json.num(state, "sinceMs");
            long start = since == null ? sems.dataTimeMs : since.longValue();
            long end = sems.dataTimeMs;
            if (end > start) {
                log.add(Json.map("startMs", (double) start, "endMs", (double) end));
                while (log.size() > KEEP) log.remove(0);
            }
            state.put("open", false);
            state.remove("sinceMs");
            if (s.alertOutage) {
                out.add(new AlertChecker.Alert("outage", "Power or internet is back",
                        "Readings from your house resumed at " + clock(end, zone) + ", after about "
                                + duration(Math.max(0, end - start)) + " (from " + clock(start, zone) + ")."));
            }
        }
        return out;
    }

    /** Count and total time of interruptions that started within [from, toExclusive). */
    static Map<String, Object> within(List<Object> log, LocalDate from, LocalDate toExclusive, ZoneId zone) {
        int n = 0;
        long total = 0;
        if (log != null) {
            for (Object o : log) {
                Double a = Json.num(o, "startMs"), b = Json.num(o, "endMs");
                if (a == null || b == null) continue;
                LocalDate d = Instant.ofEpochMilli(a.longValue()).atZone(zone).toLocalDate();
                if (d.isBefore(from) || !d.isBefore(toExclusive)) continue;
                n++;
                total += (long) (b - a);
            }
        }
        return Json.map("count", (double) n, "minutes", (double) Math.round(total / 60_000.0));
    }

    /** Adds "outage" (current state), "outages" (newest first) and per-period totals for the screen. */
    public static void annotate(Map<String, Object> combined, Map<String, Object> state, List<Object> log,
                                BillingCycle c, LocalDate today, long nowMs, ZoneId zone) {
        Map<String, Object> now = new LinkedHashMap<>();
        now.put("open", isOpen(state));
        if (isOpen(state)) now.put("sinceMs", Json.num(state, "sinceMs"));
        combined.put("outage", now);
        List<Object> newest = new ArrayList<>();
        if (log != null) for (int i = log.size() - 1; i >= 0 && newest.size() < 60; i--) newest.add(log.get(i));
        combined.put("outages", newest);
        Map<String, Object> bill = Json.obj(combined, "bill");
        if (bill != null) bill.put("outages", within(log, c.start, today.plusDays(1), zone));
        Map<String, Object> last = Json.obj(combined, "lastBill");
        if (last != null) last.put("outages", within(log, c.prevStart, c.start, zone));
    }
}

package com.solarhub.app.core;

import java.util.Map;

/**
 * The backup file: settings, logged meter readings and the day-by-day history.
 * Passwords and the SolisCloud API secret are deliberately left out.
 */
public final class Backup {
    public static final String APP = "Solar Hub";
    public static final int FORMAT = 1;

    private Backup() { }

    public static String build(Settings s, String semsEmail, String solisEmail, String solisKeyId,
                               MeterLog log, Ledger ledger, long nowMs) {
        return build(s, semsEmail, solisEmail, solisKeyId, log, ledger, null, nowMs);
    }

    public static String build(Settings s, String semsEmail, String solisEmail, String solisKeyId,
                               MeterLog log, Ledger ledger, java.util.List<Object> outages, long nowMs) {
        Map<String, Object> m = Json.map(
                "app", APP,
                "format", (double) FORMAT,
                "exportedAtMs", (double) nowMs,
                "note", "Solar Hub backup. Passwords are not included; enter them again after restoring.",
                "settings", s.toMap(),
                "accounts", Json.map("semsEmail", semsEmail, "solisEmail", solisEmail, "solisKeyId", solisKeyId),
                "meterLog", log.toList(),
                "ledger", ledger.toMap(),
                "outages", outages == null ? new java.util.ArrayList<Object>() : outages);
        return Json.stringify(m);
    }

    /** What a backup file holds, ready to merge. */
    public static class Contents {
        public Settings settings;
        public String semsEmail, solisEmail, solisKeyId;
        public MeterLog log;
        public Ledger ledger;
        public java.util.List<Object> outages = new java.util.ArrayList<>();
        public long exportedAtMs;
    }

    /** @throws IllegalArgumentException when the file is not a Solar Hub backup */
    public static Contents parse(String text) {
        Map<String, Object> m;
        try {
            // Leading value only: a file rewritten without truncation may carry old bytes after it.
            Object o = Json.parseLeading(text == null ? "" : text.replace("\uFEFF", ""));
            if (!(o instanceof Map)) throw new IllegalArgumentException("not an object");
            @SuppressWarnings("unchecked")
            Map<String, Object> mm = (Map<String, Object>) o;
            m = mm;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("This file isn't a Solar Hub backup.");
        }
        if (!APP.equals(Json.str(m, "app"))) throw new IllegalArgumentException("This file isn't a Solar Hub backup.");
        Double f = Json.num(m, "format");
        if (f == null || f > FORMAT) throw new IllegalArgumentException("This backup is from a newer version of Solar Hub. Update the app first.");
        Contents c = new Contents();
        c.settings = Settings.fromMap(Json.obj(m, "settings"));
        Map<String, Object> a = Json.obj(m, "accounts");
        c.semsEmail = Json.str(a, "semsEmail");
        c.solisEmail = Json.str(a, "solisEmail");
        c.solisKeyId = Json.str(a, "solisKeyId");
        c.log = MeterLog.fromList(m.get("meterLog"));
        c.ledger = Ledger.fromMap(Json.obj(m, "ledger"));
        java.util.List<Object> o = Json.arr(m, "outages");
        if (o != null) for (Object x : o) if (Json.num(x, "startMs") != null && Json.num(x, "endMs") != null) c.outages.add(x);
        Double t = Json.num(m, "exportedAtMs");
        c.exportedAtMs = t == null ? 0 : t.longValue();
        return c;
    }
}

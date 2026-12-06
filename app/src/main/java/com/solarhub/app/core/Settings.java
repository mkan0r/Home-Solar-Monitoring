package com.solarhub.app.core;

import java.util.Map;

/** User settings that are not secret (credentials live in the encrypted store). */
public class Settings {
    /** PELCO II residential rate, November 2026 (₱/kWh, all charges included). */
    public static final double DEFAULT_RETAIL_RATE = 11.4370;
    /** PELCO II generation charge, October 2026 — what net-metering exports are credited at. */
    public static final double DEFAULT_EXPORT_RATE = 6.0514;

    public double retailRate = DEFAULT_RETAIL_RATE;
    public double exportRate = DEFAULT_EXPORT_RATE;
    public boolean netMeteringApproved = false;
    /** Which meter reports grid import/export: auto, sems, solis or sum. */
    public String gridSource = "auto";
    public boolean alertOffline = true;
    public boolean alertHighGrid = true;
    public double highGridKw = 3.0;
    public int refreshMinutes = 15;
    public int staleMinutes = 45;
    public String solisStationId;      // chosen SolisCloud plant (filled after sign-in)
    public String solisStationName;

    // PELCO II bill
    public int readingDay = 13;        // meter reading / cut-off day of the month
    public int dueDay = 22;            // payment due day of the month
    public int remindDaysBefore = 3;
    public boolean billReminders = true;
    public String accountAlias = "";
    public String accountNumber = "";
    public java.util.List<String> paidDueDates = new java.util.ArrayList<>(); // due dates (yyyy-MM-dd) marked as paid
    public String periodStart;         // optional: reading date that opened the current period
    public String periodEnd;           // optional: expected next reading date
    public boolean autoBackup = false; // rewrite the chosen backup file once a day
    public String theme = "auto";      // auto (follow the phone), light or dark
    public boolean alertOutage = true; // possible power outage / home internet down
    public String refreshStyle = "classic"; // pull-to-refresh sun: classic, chase, petal, outline or beads
    public static final java.util.List<String> REFRESH_STYLES =
            java.util.Arrays.asList("classic", "chase", "petal", "outline", "beads");
    public String billTrackingSince;   // bills due before this date are not tracked

    static boolean isDate(Object o) {
        if (o == null || !o.toString().matches("\\d{4}-\\d{2}-\\d{2}")) return false;
        try { java.time.LocalDate.parse(o.toString()); return true; } catch (Exception e) { return false; }
    }

    public boolean isPaid(String dueDate) { return dueDate != null && paidDueDates.contains(dueDate); }

    public Map<String, Object> toMap() {
        return Json.map("retailRate", retailRate, "exportRate", exportRate,
                "netMeteringApproved", netMeteringApproved, "gridSource", gridSource,
                "alertOffline", alertOffline, "alertHighGrid", alertHighGrid, "highGridKw", highGridKw,
                "refreshMinutes", (double) refreshMinutes, "staleMinutes", (double) staleMinutes,
                "solisStationId", solisStationId, "solisStationName", solisStationName,
                "readingDay", (double) readingDay, "dueDay", (double) dueDay,
                "remindDaysBefore", (double) remindDaysBefore, "billReminders", billReminders,
                "accountAlias", accountAlias, "accountNumber", accountNumber,
                "paidDueDates", new java.util.ArrayList<Object>(paidDueDates), "billTrackingSince", billTrackingSince,
                "periodStart", periodStart, "periodEnd", periodEnd, "autoBackup", autoBackup,
                "theme", theme, "alertOutage", alertOutage, "refreshStyle", refreshStyle);
    }

    public static Settings fromMap(Map<String, Object> m) {
        Settings s = new Settings();
        if (m == null) return s;
        Double d;
        if ((d = Json.num(m, "retailRate")) != null && d > 0 && d < 100) s.retailRate = d;
        if ((d = Json.num(m, "exportRate")) != null && d >= 0 && d < 100) s.exportRate = d;
        if (m.get("netMeteringApproved") instanceof Boolean) s.netMeteringApproved = (Boolean) m.get("netMeteringApproved");
        String g = Json.str(m, "gridSource");
        if (g != null && (g.equals("auto") || g.equals("sems") || g.equals("solis") || g.equals("sum"))) s.gridSource = g;
        if (m.get("alertOffline") instanceof Boolean) s.alertOffline = (Boolean) m.get("alertOffline");
        if (m.get("alertHighGrid") instanceof Boolean) s.alertHighGrid = (Boolean) m.get("alertHighGrid");
        if ((d = Json.num(m, "highGridKw")) != null && d > 0 && d < 1000) s.highGridKw = d;
        if ((d = Json.num(m, "refreshMinutes")) != null) s.refreshMinutes = Math.max(15, Math.min(180, d.intValue()));
        if ((d = Json.num(m, "staleMinutes")) != null) s.staleMinutes = Math.max(15, Math.min(240, d.intValue()));
        s.solisStationId = Json.str(m, "solisStationId");
        s.solisStationName = Json.str(m, "solisStationName");
        if ((d = Json.num(m, "readingDay")) != null) s.readingDay = Math.max(1, Math.min(31, d.intValue()));
        if ((d = Json.num(m, "dueDay")) != null) s.dueDay = Math.max(1, Math.min(31, d.intValue()));
        if ((d = Json.num(m, "remindDaysBefore")) != null) s.remindDaysBefore = Math.max(0, Math.min(14, d.intValue()));
        if (m.get("billReminders") instanceof Boolean) s.billReminders = (Boolean) m.get("billReminders");
        String a = Json.str(m, "accountAlias");
        if (a != null) s.accountAlias = a.trim().length() > 40 ? a.trim().substring(0, 40) : a.trim();
        String n = Json.str(m, "accountNumber");
        if (n != null) s.accountNumber = n.trim().length() > 40 ? n.trim().substring(0, 40) : n.trim();
        java.util.List<Object> paid = Json.arr(m, "paidDueDates");
        if (paid != null) for (Object o : paid) if (isDate(o)) s.paidDueDates.add(o.toString());
        String oldPaid = Json.str(m, "paidDueDate"); // version 1.0.2
        if (isDate(oldPaid) && !s.paidDueDates.contains(oldPaid)) s.paidDueDates.add(oldPaid);
        while (s.paidDueDates.size() > 60) s.paidDueDates.remove(0);
        String ps = Json.str(m, "periodStart");
        s.periodStart = isDate(ps) ? ps : null;
        String pe = Json.str(m, "periodEnd");
        s.periodEnd = isDate(pe) ? pe : null;
        if (m.get("autoBackup") instanceof Boolean) s.autoBackup = (Boolean) m.get("autoBackup");
        String th = Json.str(m, "theme");
        if (th != null && (th.equals("auto") || th.equals("light") || th.equals("dark"))) s.theme = th;
        if (m.get("alertOutage") instanceof Boolean) s.alertOutage = (Boolean) m.get("alertOutage");
        String rs = Json.str(m, "refreshStyle");
        if (rs != null && REFRESH_STYLES.contains(rs)) s.refreshStyle = rs;
        s.billTrackingSince = Json.str(m, "billTrackingSince");
        return s;
    }
}

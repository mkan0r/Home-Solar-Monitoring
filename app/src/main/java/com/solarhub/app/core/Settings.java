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

    public Map<String, Object> toMap() {
        return Json.map("retailRate", retailRate, "exportRate", exportRate,
                "netMeteringApproved", netMeteringApproved, "gridSource", gridSource,
                "alertOffline", alertOffline, "alertHighGrid", alertHighGrid, "highGridKw", highGridKw,
                "refreshMinutes", (double) refreshMinutes, "staleMinutes", (double) staleMinutes,
                "solisStationId", solisStationId, "solisStationName", solisStationName);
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
        return s;
    }
}

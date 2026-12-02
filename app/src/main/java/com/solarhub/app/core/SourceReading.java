package com.solarhub.app.core;

import java.util.Map;

/**
 * One portal's view of the house at one moment. Powers are in watts, energies in kWh.
 * Grid power follows one convention everywhere in this app: positive = importing from
 * PELCO II, negative = exporting to the grid. A null value means "not measured".
 */
public class SourceReading {
    public static final String SOLIS = "solis";
    public static final String SEMS = "sems";

    public String source;          // SOLIS or SEMS
    public String label;           // "SolisCloud" / "SEMS+"
    public boolean ok;             // data fetched successfully this round
    public String error;           // human readable reason when !ok
    public boolean needsLogin;     // portal wants the user to sign in again
    public long fetchedAtMs;       // when the app fetched it
    public long dataTimeMs;        // portal's own timestamp of the reading (0 = unknown)
    public String status;          // "online", "offline", "alarm", "waiting" or null
    public String stationName;

    // live
    public Double pvW;
    public Double gridW;
    public Double loadReportedW;   // the portal's own consumption figure (diagnostics only)

    // today
    public Double pvTodayKwh;
    public Double importTodayKwh;
    public Double exportTodayKwh;
    public Double loadTodayReportedKwh;

    // this calendar month
    public Double pvMonthKwh;
    public Double importMonthKwh;
    public Double exportMonthKwh;
    public Double loadMonthReportedKwh;

    public boolean hasMeter() { return gridW != null || importTodayKwh != null || exportTodayKwh != null; }

    public static SourceReading failed(String source, String label, String error, boolean needsLogin) {
        SourceReading r = new SourceReading();
        r.source = source;
        r.label = label;
        r.ok = false;
        r.error = error;
        r.needsLogin = needsLogin;
        r.fetchedAtMs = System.currentTimeMillis();
        return r;
    }

    public Map<String, Object> toMap() {
        return Json.map(
                "source", source, "label", label, "ok", ok, "error", error,
                "needsLogin", needsLogin, "fetchedAtMs", (double) fetchedAtMs,
                "dataTimeMs", (double) dataTimeMs, "status", status, "stationName", stationName,
                "pvW", pvW, "gridW", gridW, "loadReportedW", loadReportedW,
                "pvTodayKwh", pvTodayKwh, "importTodayKwh", importTodayKwh,
                "exportTodayKwh", exportTodayKwh, "loadTodayReportedKwh", loadTodayReportedKwh,
                "pvMonthKwh", pvMonthKwh, "importMonthKwh", importMonthKwh,
                "exportMonthKwh", exportMonthKwh, "loadMonthReportedKwh", loadMonthReportedKwh);
    }

    public static SourceReading fromMap(Map<String, Object> m) {
        if (m == null) return null;
        SourceReading r = new SourceReading();
        r.source = Json.str(m, "source");
        r.label = Json.str(m, "label");
        r.ok = Boolean.TRUE.equals(m.get("ok"));
        r.error = Json.str(m, "error");
        r.needsLogin = Boolean.TRUE.equals(m.get("needsLogin"));
        Double f = Json.num(m, "fetchedAtMs");
        r.fetchedAtMs = f == null ? 0 : f.longValue();
        Double d = Json.num(m, "dataTimeMs");
        r.dataTimeMs = d == null ? 0 : d.longValue();
        r.status = Json.str(m, "status");
        r.stationName = Json.str(m, "stationName");
        r.pvW = Json.num(m, "pvW");
        r.gridW = Json.num(m, "gridW");
        r.loadReportedW = Json.num(m, "loadReportedW");
        r.pvTodayKwh = Json.num(m, "pvTodayKwh");
        r.importTodayKwh = Json.num(m, "importTodayKwh");
        r.exportTodayKwh = Json.num(m, "exportTodayKwh");
        r.loadTodayReportedKwh = Json.num(m, "loadTodayReportedKwh");
        r.pvMonthKwh = Json.num(m, "pvMonthKwh");
        r.importMonthKwh = Json.num(m, "importMonthKwh");
        r.exportMonthKwh = Json.num(m, "exportMonthKwh");
        r.loadMonthReportedKwh = Json.num(m, "loadMonthReportedKwh");
        return r;
    }
}

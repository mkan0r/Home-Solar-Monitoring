package com.solarhub.app.core;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a SolisCloud plant snapshot into a SourceReading.
 *
 * The web portal's station/detailMix and the official API's stationDetail return the same
 * fields. Every numeric field X has a companion XStr with its unit ("W", "kW", "kWh", "MWh"),
 * and psum is the grid power with positive = export.
 */
public final class SolisParser {
    private SolisParser() { }

    public static Double watts(Map<String, Object> d, String key) {
        Double v = Json.num(d, key);
        if (v == null) return null;
        String unit = Json.str(d, key + "Str");
        if (unit == null) return v; // assume watts rather than invent a 1000x error
        switch (unit.trim().toLowerCase(Locale.ROOT)) {
            case "kw": return v * 1_000;
            case "mw": return v * 1_000_000;
            case "gw": return v * 1_000_000_000;
            default: return v;
        }
    }

    public static Double kwh(Map<String, Object> d, String key) {
        Double v = Json.num(d, key);
        if (v == null) return null;
        String unit = Json.str(d, key + "Str");
        if (unit == null) return v; // SolisCloud energies default to kWh
        switch (unit.trim().toLowerCase(Locale.ROOT)) {
            case "wh": return v / 1_000;
            case "mwh": return v * 1_000;
            case "gwh": return v * 1_000_000;
            default: return v;
        }
    }

    private static Double firstKwh(Map<String, Object> d, String... keys) {
        for (String k : keys) {
            Double v = kwh(d, k);
            if (v != null) return v;
        }
        return null;
    }

    /** True when a grid meter is feeding the plant (lifetime import or export above zero). */
    public static boolean hasGridMeter(Map<String, Object> d) {
        Double imp = kwh(d, "gridPurchasedTotalEnergy");
        Double exp = kwh(d, "gridSellTotalEnergy");
        return (imp != null && imp > 0) || (exp != null && exp > 0);
    }

    /**
     * @param body the whole response ({"success":true,"code":"0","data":{...}}) or just the data object
     */
    public static SourceReading parse(Map<String, Object> body) {
        Map<String, Object> d = Json.obj(body, "data");
        if (d == null) d = body;

        SourceReading r = new SourceReading();
        r.source = SourceReading.SOLIS;
        r.label = "SolisCloud";
        r.fetchedAtMs = System.currentTimeMillis();
        r.stationName = Json.str(d, "stationName");

        Double ts = Json.num(d, "dataTimestamp");
        if (ts != null) r.dataTimeMs = ts > 1e11 ? ts.longValue() : ts.longValue() * 1000L;

        String state = Json.str(d, "state");
        if ("1".equals(state)) r.status = "online";
        else if ("2".equals(state)) r.status = "offline";
        else if ("3".equals(state)) r.status = "alarm";

        r.pvW = watts(d, "power");
        r.pvTodayKwh = kwh(d, "dayEnergy");
        r.pvMonthKwh = kwh(d, "monthEnergy");

        if (hasGridMeter(d)) {
            Double psum = watts(d, "psum");
            r.gridW = psum == null ? null : -psum;
            r.loadReportedW = watts(d, "familyLoadPower");
            r.importTodayKwh = kwh(d, "gridPurchasedDayEnergy");
            r.exportTodayKwh = kwh(d, "gridSellDayEnergy");
            r.importMonthKwh = kwh(d, "gridPurchasedMonthEnergy");
            r.exportMonthKwh = kwh(d, "gridSellMonthEnergy");
            r.loadTodayReportedKwh = firstKwh(d, "homeLoadEnergy", "homeLoadTodayEnergy");
            r.loadMonthReportedKwh = kwh(d, "homeLoadMonthEnergy");
        }
        r.ok = r.pvW != null || r.pvTodayKwh != null;
        if (!r.ok) r.error = "SolisCloud answered, but without power figures";
        return r;
    }

    /** Plant ids from a station/list (web) or userStationList (API) response. */
    @SuppressWarnings("unchecked")
    public static java.util.List<String[]> stations(Map<String, Object> body) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        Map<String, Object> data = Json.obj(body, "data");
        Map<String, Object> page = data == null ? null : Json.obj(data, "page");
        List<Object> records = page == null ? null : Json.arr(page, "records");
        if (records == null && data != null) records = Json.arr(data, "records");
        if (records == null) return out;
        for (Object o : records) {
            if (!(o instanceof Map)) continue;
            String id = Json.str(o, "id");
            if (id == null) continue;
            String name = Json.str(o, "stationName");
            out.add(new String[] { id, name == null ? id : name });
        }
        return out;
    }
}

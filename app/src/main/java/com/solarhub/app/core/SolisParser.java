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

    /**
     * Daily points from the portal's month chart (chart/station/month).
     * @param month the "yyyy-MM" the page asked for, used when a point only carries a day number
     * @return date -> [solar, bought, sent out] in kWh
     */
    public static Map<String, Double[]> monthChart(Map<String, Object> body, String month) {
        Map<String, Double[]> out = new java.util.TreeMap<>();
        Object data = body.get("data");
        if (data instanceof Map) {
            Object inner = Json.get(data, "records");
            if (inner == null) inner = Json.get(data, "list");
            data = inner;
        }
        if (!(data instanceof List)) return out;
        for (Object o : (List<?>) data) {
            if (!(o instanceof Map)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> p = (Map<String, Object>) o;
            String date = dayKey(Json.str(p, "dateStr"), month);
            if (date == null) date = dayKey(Json.str(p, "date"), month);
            if (date == null) continue;
            out.put(date, new Double[] { kwh(p, "energy"), kwh(p, "gridPurchasedEnergy"), kwh(p, "gridSellEnergy") });
        }
        return out;
    }

    static String dayKey(String raw, String month) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.matches("\\d{4}-\\d{2}-\\d{2}.*")) return t.substring(0, 10);
        if (t.matches("\\d{4}/\\d{1,2}/\\d{1,2}")) {
            String[] a = t.split("/");
            return String.format(Locale.ROOT, "%s-%02d-%02d", a[0], Integer.parseInt(a[1]), Integer.parseInt(a[2]));
        }
        if (month != null && month.matches("\\d{4}-\\d{2}")) {
            if (t.matches("\\d{1,2}")) return String.format(Locale.ROOT, "%s-%02d", month, Integer.parseInt(t));
            if (t.matches("\\d{2}-\\d{2}")) return month.substring(0, 4) + "-" + t;
        }
        return null;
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

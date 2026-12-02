package com.solarhub.app.core;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Day-by-day energy kept on the phone, per portal: solar made, kWh bought, kWh sent out.
 * Filled from each refresh's "today" totals and from history the portals provide, so that
 * billing periods (e.g. 13th to 12th) can be added up even though the portals think in
 * calendar months.
 */
public class Ledger {
    public static final int PV = 0, IMP = 1, EXP = 2;
    public static final int KEEP_DAYS = 3 * 366; // three years

    /** source -> date (yyyy-MM-dd) -> [pv, import, export], each may be null */
    private final Map<String, TreeMap<String, Double[]>> days = new LinkedHashMap<>();

    private TreeMap<String, Double[]> of(String source) {
        TreeMap<String, Double[]> m = days.get(source);
        if (m == null) {
            m = new TreeMap<>();
            days.put(source, m);
        }
        return m;
    }

    public Double[] get(String source, String date) {
        TreeMap<String, Double[]> m = days.get(source);
        return m == null ? null : m.get(date);
    }

    /**
     * Today's running totals: only ever grow during a day, so keep the larger value
     * (a portal hiccup that reports 0 must not wipe the day).
     */
    public void recordRunning(String source, String date, Double pv, Double imp, Double exp) {
        Double[] d = of(source).get(date);
        if (d == null) d = new Double[3];
        d[PV] = max(d[PV], pv);
        d[IMP] = max(d[IMP], imp);
        d[EXP] = max(d[EXP], exp);
        of(source).put(date, d);
    }

    /** A finished day from the portal's own history: replaces what we had for the given fields. */
    public void putHistory(String source, String date, Double pv, Double imp, Double exp) {
        Double[] d = of(source).get(date);
        if (d == null) d = new Double[3];
        if (pv != null) d[PV] = pv;
        if (imp != null) d[IMP] = imp;
        if (exp != null) d[EXP] = exp;
        of(source).put(date, d);
    }

    private static Double max(Double a, Double b) {
        if (a == null) return b;
        if (b == null) return a;
        return Math.max(a, b);
    }

    /** Sum of one field over [from, toInclusive]; result[0] = total or null, result[1] = days without a value. */
    public double[] sum(String source, int field, LocalDate from, LocalDate toInclusive) {
        TreeMap<String, Double[]> m = days.get(source);
        double total = 0;
        int missing = 0, found = 0;
        for (LocalDate d = from; !d.isAfter(toInclusive); d = d.plusDays(1)) {
            Double[] v = m == null ? null : m.get(d.toString());
            if (v == null || v[field] == null) missing++;
            else { total += v[field]; found++; }
        }
        return new double[] { found == 0 ? Double.NaN : total, missing };
    }

    public void prune(LocalDate today) {
        String cutoff = today.minusDays(KEEP_DAYS).toString();
        for (TreeMap<String, Double[]> m : days.values()) m.headMap(cutoff).clear();
    }

    /** Fills gaps from another ledger (e.g. a restored backup); figures already here win. */
    public int merge(Ledger other) {
        int filled = 0;
        for (Map.Entry<String, TreeMap<String, Double[]>> s : other.days.entrySet()) {
            for (Map.Entry<String, Double[]> e : s.getValue().entrySet()) {
                Double[] mine = of(s.getKey()).get(e.getKey());
                if (mine == null) {
                    of(s.getKey()).put(e.getKey(), e.getValue().clone());
                    filled++;
                } else {
                    for (int k = 0; k < 3; k++) if (mine[k] == null && e.getValue()[k] != null) { mine[k] = e.getValue()[k]; filled++; }
                }
            }
        }
        return filled;
    }

    /** Earliest day with any figure for a source, or null. */
    public String firstDay(String source) {
        TreeMap<String, Double[]> m = days.get(source);
        return m == null || m.isEmpty() ? null : m.firstKey();
    }

    public int dayCount(String source) {
        TreeMap<String, Double[]> m = days.get(source);
        return m == null ? 0 : m.size();
    }

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, TreeMap<String, Double[]>> s : days.entrySet()) {
            Map<String, Object> dm = new LinkedHashMap<>();
            for (Map.Entry<String, Double[]> e : s.getValue().entrySet()) {
                List<Object> v = new ArrayList<>();
                for (Double x : e.getValue()) v.add(x);
                dm.put(e.getKey(), v);
            }
            out.put(s.getKey(), dm);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static Ledger fromMap(Map<String, Object> m) {
        Ledger l = new Ledger();
        if (m == null) return l;
        for (Map.Entry<String, Object> s : m.entrySet()) {
            if (!(s.getValue() instanceof Map)) continue;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) s.getValue()).entrySet()) {
                if (!(e.getValue() instanceof List)) continue;
                List<Object> v = (List<Object>) e.getValue();
                Double[] d = new Double[3];
                for (int k = 0; k < 3 && k < v.size(); k++) d[k] = Json.toNum(v.get(k));
                l.of(s.getKey()).put(e.getKey(), d);
            }
        }
        return l;
    }
}

package com.solarhub.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Adds the two portals together into one picture of the house.
 *
 * Both inverters feed the same house, and the grid meter(s) sit on the main line, so:
 *   solar  = Solis PV + GoodWe PV
 *   grid   = one meter's reading (+ import / - export), or the sum when meters are on separate circuits
 *   house  = solar + import - export
 *   self-used solar = solar - export
 */
public final class Combiner {
    private Combiner() { }

    static Double add(Double a, Double b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + b;
    }

    static Double clamp0(Double v) { return v == null ? null : Math.max(0, v); }

    private static Double round(Double v, int places) {
        if (v == null) return null;
        double p = Math.pow(10, places);
        return Math.round(v * p) / p;
    }

    /** Picks which reading supplies the grid figures. */
    static String meterFor(SourceReading solis, SourceReading sems, String mode) {
        boolean semsMeter = sems != null && sems.ok && sems.hasMeter();
        boolean solisMeter = solis != null && solis.ok && solis.hasMeter();
        switch (mode == null ? "auto" : mode) {
            case "sems": return semsMeter ? "sems" : null;
            case "solis": return solisMeter ? "solis" : null;
            case "sum":
                if (semsMeter && solisMeter) return "sum";
                return semsMeter ? "sems" : (solisMeter ? "solis" : null);
            default:
                return semsMeter ? "sems" : (solisMeter ? "solis" : null);
        }
    }

    private interface Field { Double get(SourceReading r); }

    private static Double grid(SourceReading solis, SourceReading sems, String meter, Field f) {
        if (meter == null) return null;
        switch (meter) {
            case "sems": return f.get(sems);
            case "solis": return f.get(solis);
            default: return add(f.get(sems), f.get(solis));
        }
    }

    private static Double pv(SourceReading solis, SourceReading sems, Field f, boolean[] partial) {
        Double a = solis != null && solis.ok ? f.get(solis) : null;
        Double b = sems != null && sems.ok ? f.get(sems) : null;
        if (a == null || b == null) partial[0] = true;
        return add(a, b);
    }

    /** Energy block (today or month). */
    private static Map<String, Object> energy(Double solar, Double imp, Double exp, Settings s, boolean partial,
                                              boolean monthly) {
        Double house = null, selfUsed = null, sufficiency = null;
        if (solar != null && imp != null && exp != null) {
            house = Math.max(0, solar + imp - exp);
        }
        if (solar != null) {
            selfUsed = Math.max(0, solar - (exp == null ? 0 : exp));
            if (house != null) selfUsed = Math.min(selfUsed, house);
        }
        if (house != null && house > 0 && selfUsed != null) sufficiency = Math.min(100, 100.0 * selfUsed / house);
        Double savings = selfUsed == null ? null : selfUsed * s.retailRate;
        Double gridCost = imp == null ? null : imp * s.retailRate;
        Double exportCredit = exp == null ? null : exp * s.exportRate;
        Double totalBenefit = savings == null ? null
                : savings + (s.netMeteringApproved && exportCredit != null ? exportCredit : 0);
        Map<String, Object> m = Json.map(
                "solarKwh", round(solar, 2), "importKwh", round(imp, 2), "exportKwh", round(exp, 2),
                "houseKwh", round(house, 2), "selfUsedKwh", round(selfUsed, 2),
                "selfSufficiencyPct", round(sufficiency, 0),
                "savingsPhp", round(savings, 2), "gridCostPhp", round(gridCost, 2),
                "exportCreditPhp", round(exportCredit, 2), "totalBenefitPhp", round(totalBenefit, 2),
                "partial", partial);
        if (monthly && gridCost != null) {
            double credit = s.netMeteringApproved && exportCredit != null ? exportCredit : 0;
            m.put("billEstimatePhp", round(Math.max(0, gridCost - credit), 2));
            m.put("billWithoutSolarPhp", house == null ? null : round(house * s.retailRate, 2));
        }
        return m;
    }

    public static Map<String, Object> combine(SourceReading solis, SourceReading sems, Settings s, long nowMs) {
        List<Object> warnings = new ArrayList<>();
        String meter = meterFor(solis, sems, s.gridSource);

        // ---- live
        boolean[] livePartial = { false };
        Double solarW = pv(solis, sems, r -> r.pvW, livePartial);
        Double gridW = grid(solis, sems, meter, r -> r.gridW);
        Double importW = gridW == null ? null : Math.max(0, gridW);
        Double exportW = gridW == null ? null : Math.max(0, -gridW);
        Double houseW = (solarW == null || gridW == null) ? null : Math.max(0, solarW + gridW);
        Double selfUseW = solarW == null ? null : Math.max(0, solarW - (exportW == null ? 0 : exportW));

        Map<String, Object> live = Json.map(
                "solarW", round(solarW, 0),
                "solisPvW", solis != null && solis.ok ? round(solis.pvW, 0) : null,
                "semsPvW", sems != null && sems.ok ? round(sems.pvW, 0) : null,
                "gridW", round(gridW, 0), "importW", round(importW, 0), "exportW", round(exportW, 0),
                "houseW", round(houseW, 0), "selfUseW", round(selfUseW, 0),
                "partial", livePartial[0], "meter", meter);

        // ---- today and month
        boolean[] dayPartial = { false };
        Double solarToday = pv(solis, sems, r -> r.pvTodayKwh, dayPartial);
        Map<String, Object> today = energy(solarToday,
                grid(solis, sems, meter, r -> r.importTodayKwh),
                grid(solis, sems, meter, r -> r.exportTodayKwh), s, dayPartial[0], false);

        boolean[] monthPartial = { false };
        Double solarMonth = pv(solis, sems, r -> r.pvMonthKwh, monthPartial);
        Map<String, Object> month = energy(solarMonth,
                grid(solis, sems, meter, r -> r.importMonthKwh),
                grid(solis, sems, meter, r -> r.exportMonthKwh), s, monthPartial[0], true);

        // ---- warnings
        for (SourceReading r : new SourceReading[] { solis, sems }) {
            if (r == null) continue;
            if (!r.ok) {
                warnings.add(r.label + ": " + (r.error == null ? "no data" : r.error));
            } else if (r.error != null) {
                warnings.add(r.label + ": " + r.error);
            } else if (r.dataTimeMs > 0 && nowMs - r.dataTimeMs > s.staleMinutes * 60_000L) {
                warnings.add(r.label + ": last reading is " + ((nowMs - r.dataTimeMs) / 60_000L) + " min old");
            }
        }
        if (meter == null) {
            warnings.add("No grid meter reading — house usage and grid figures are unavailable");
        } else if (!"auto".equals(s.gridSource) && !meter.equals(s.gridSource)) {
            warnings.add("Grid figures taken from " + (meter.equals("sems") ? "SEMS+" : "SolisCloud")
                    + " because the chosen meter has no reading");
        }

        return Json.map(
                "generatedAtMs", (double) nowMs,
                "live", live, "today", today, "month", month,
                "solis", solis == null ? null : solis.toMap(),
                "sems", sems == null ? null : sems.toMap(),
                "settings", s.toMap(),
                "warnings", warnings);
    }
}

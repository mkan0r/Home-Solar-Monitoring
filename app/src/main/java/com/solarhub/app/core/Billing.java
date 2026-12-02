package com.solarhub.app.core;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Billing-period figures from the day-by-day ledger: the current and last PELCO II period,
 * past periods (history), the comparison with meter readings the user logged, and the
 * bill due-date reminders.
 */
public final class Billing {
    private Billing() { }

    static final int MAX_HISTORY = 37;

    private static Double val(double[] sum) { return Double.isNaN(sum[0]) ? null : sum[0]; }

    private static Double add(Double a, Double b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + b;
    }

    private static List<String> meterSources(String meter) {
        List<String> ms = new ArrayList<>();
        if (meter == null) return ms;
        if (meter.equals("sum")) { ms.add(SourceReading.SEMS); ms.add(SourceReading.SOLIS); }
        else ms.add(meter);
        return ms;
    }

    /** kWh bought over [from, toInclusive] from the meter in use; [kWh or NaN, days missing]. */
    static double[] imported(Ledger l, String meter, LocalDate from, LocalDate toInclusive) {
        double total = 0;
        double missing = 0;
        boolean any = false;
        for (String m : meterSources(meter)) {
            double[] i = l.sum(m, Ledger.IMP, from, toInclusive);
            if (!Double.isNaN(i[0])) { total += i[0]; any = true; }
            missing = Math.max(missing, i[1]);
        }
        return new double[] { any ? total : Double.NaN, missing };
    }

    /** Totals for the days [from, toInclusive] using the same meter choice as the live figures. */
    static Map<String, Object> period(Ledger l, Settings s, String meter, List<String> sources,
                                      LocalDate from, LocalDate toInclusive) {
        Double solar = null;
        boolean partial = false;
        Map<String, Object> missing = Json.map();
        for (String src : sources) {
            double[] pv = l.sum(src, Ledger.PV, from, toInclusive);
            solar = add(solar, val(pv));
            if (pv[1] > 0) partial = true;
            missing.put(src, pv[1]);
        }
        Double imp = null, exp = null;
        for (String m : meterSources(meter)) {
            double[] i = l.sum(m, Ledger.IMP, from, toInclusive);
            double[] e = l.sum(m, Ledger.EXP, from, toInclusive);
            imp = add(imp, val(i));
            exp = add(exp, val(e));
            if (i[1] > 0 || e[1] > 0) partial = true;
            missing.put(m + "Grid", Math.max(i[1], e[1]));
        }
        Map<String, Object> m = Combiner.energy(solar, imp, exp, s, partial, true);
        m.put("start", from.toString());
        m.put("last", toInclusive.toString());
        m.put("missingDays", missing);
        return m;
    }

    /** "paid", "untracked" (due before the app was set up), "due" or "overdue". */
    static String status(Settings s, LocalDate due, LocalDate today) {
        if (s.isPaid(due.toString())) return "paid";
        if (s.billTrackingSince != null && due.toString().compareTo(s.billTrackingSince) < 0) return "untracked";
        return today.isAfter(due) ? "overdue" : "due";
    }

    /**
     * Adds "bill", "lastBill", "history", "readings" and "account" to the combined figures.
     * @param sources portals that are set up (their solar counts)
     * @param meter   "sems", "solis", "sum" or null, as chosen for the live figures
     */
    public static void addTo(Map<String, Object> combined, Ledger l, Settings s, MeterLog log, String meter,
                             List<String> sources, LocalDate today) {
        BillingCycle c = BillingCycle.from(s, log, today);

        // ---- current period, so far
        Map<String, Object> bill = period(l, s, meter, sources, c.start, today);
        int elapsed = c.daysElapsed(today);
        bill.put("end", c.end.toString());
        bill.put("days", (double) c.days());
        bill.put("daysElapsed", (double) elapsed);
        bill.put("dueDate", c.nextDue.toString());
        Double imp = Json.num(bill, "importKwh");
        Double exp = Json.num(bill, "exportKwh");
        if (imp != null && elapsed >= 3) {
            double scale = (double) c.days() / elapsed;
            double pImp = imp * scale;
            double pExp = exp == null ? 0 : exp * scale;
            double cost = pImp * s.retailRate - (s.netMeteringApproved ? pExp * s.exportRate : 0);
            bill.put("projectedImportKwh", Combiner.round(pImp, 0));
            bill.put("projectedBillPhp", Combiner.round(Math.max(0, cost), 0));
        }

        // ---- last completed period
        Map<String, Object> last = period(l, s, meter, sources, c.prevStart, c.start.minusDays(1));
        last.put("end", c.start.toString());
        last.put("days", (double) c.prevDays());
        last.put("dueDate", c.lastDue.toString());
        last.put("status", status(s, c.lastDue, today));
        MeterLog.Entry closing = log == null ? null : log.pelcoOn(c.start.toString());
        if (closing != null) {
            if (closing.kwhUsed != null) last.put("pelcoKwh", closing.kwhUsed);
            if (closing.amountPhp != null) last.put("pelcoAmountPhp", closing.amountPhp);
        }

        combined.put("bill", bill);
        combined.put("lastBill", last);
        combined.put("history", history(l, s, log, meter, sources, c, today));
        combined.put("readings", readings(l, log, meter, c));
        combined.put("account", Json.map("alias", s.accountAlias, "number", s.accountNumber));
        combined.put("historyFrom", Json.map("sems", l.firstDay(SourceReading.SEMS), "solis", l.firstDay(SourceReading.SOLIS)));
    }

    /** Past billing periods, newest first, while the ledger has figures for them (up to ~3 years). */
    static List<Object> history(Ledger l, Settings s, MeterLog log, String meter, List<String> sources,
                                BillingCycle c, LocalDate today) {
        List<Object> out = new ArrayList<>();
        LocalDate end = c.start;
        int empty = 0;
        for (int i = 0; i < MAX_HISTORY && empty < 3; i++) {
            LocalDate start = c.prev(end);
            Map<String, Object> p = period(l, s, meter, sources, start, end.minusDays(1));
            if (Json.num(p, "solarKwh") == null && Json.num(p, "importKwh") == null) { empty++; end = start; continue; }
            empty = 0;
            p.put("end", end.toString());
            p.put("days", (double) (end.toEpochDay() - start.toEpochDay()));
            MeterLog.Entry closing = log == null ? null : log.pelcoOn(end.toString());
            if (closing != null) {
                if (closing.kwhUsed != null) p.put("pelcoKwh", closing.kwhUsed);
                if (closing.amountPhp != null) p.put("pelcoAmountPhp", closing.amountPhp);
            }
            out.add(p);
            end = start;
        }
        return out;
    }

    /**
     * Each logged reading next to the app's own count of kWh bought over the same days.
     * A bill's "kWh used" is compared over its billing period; a meter number is compared with
     * the previous meter number logged.
     */
    static List<Object> readings(Ledger l, MeterLog log, String meter, BillingCycle c) {
        List<Object> out = new ArrayList<>();
        if (log == null) return out;
        List<MeterLog.Entry> es = log.entries;
        for (int i = 0; i < es.size(); i++) {
            MeterLog.Entry e = es.get(i);
            Map<String, Object> m = e.toMap();
            LocalDate date = LocalDate.parse(e.date);
            Double meterKwh = null;
            LocalDate from = null;
            if (e.pelco && e.kwhUsed != null) {
                meterKwh = e.kwhUsed;
                from = c.prev(date);
            } else if (e.register != null) {
                for (int j = i - 1; j >= 0; j--) {
                    MeterLog.Entry p = es.get(j);
                    if (p.register != null && p.date.compareTo(e.date) < 0) {
                        meterKwh = e.register - p.register;
                        from = LocalDate.parse(p.date);
                        break;
                    }
                }
            }
            if (meterKwh != null && from != null && from.isBefore(date)) {
                double[] app = imported(l, meter, from, date.minusDays(1));
                m.put("from", from.toString());
                m.put("meterKwh", Combiner.round(meterKwh, 1));
                if (!Double.isNaN(app[0])) {
                    m.put("appKwh", Combiner.round(app[0], 1));
                    m.put("missingDays", app[1]);
                    double diff = app[0] - meterKwh;
                    m.put("diffKwh", Combiner.round(diff, 1));
                    if (meterKwh > 0) m.put("diffPct", Combiner.round(100 * diff / meterKwh, 1));
                }
            }
            if (e.pelco && e.amountPhp != null && e.kwhUsed != null && e.kwhUsed > 0) {
                m.put("ratePhpPerKwh", Combiner.round(e.amountPhp / e.kwhUsed, 4));
            }
            out.add(0, m); // newest first
        }
        return out;
    }

    static String nice(LocalDate d) {
        return d.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US) + ", "
                + d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US) + " " + d.getDayOfMonth();
    }

    static String shortDate(LocalDate d) {
        return d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US) + " " + d.getDayOfMonth();
    }

    /** Bill reminders: a few days before, on the due date, and the day after if still unpaid. */
    public static List<AlertChecker.Alert> reminders(Settings s, MeterLog log, Map<String, Object> combined,
                                                     Map<String, Object> state, LocalDate today, int hour) {
        List<AlertChecker.Alert> out = new ArrayList<>();
        if (!s.billReminders || hour < 8) return out;
        BillingCycle c = BillingCycle.from(s, log, today);
        LocalDate due = c.lastDue;
        String st = status(s, due, today);
        if (st.equals("paid") || st.equals("untracked")) return out;

        String who = s.accountAlias == null || s.accountAlias.isEmpty() ? "Your PELCO II bill" : s.accountAlias + "'s PELCO II bill";
        String acct = s.accountNumber == null || s.accountNumber.isEmpty() ? "" : " Account " + s.accountNumber + ".";
        Map<String, Object> last = Json.obj(combined, "lastBill");
        Double billed = Json.num(last, "pelcoAmountPhp");
        Double est = Json.num(last, "billEstimatePhp");
        String amount = billed != null ? String.format(Locale.US, " Amount: ₱%,.2f.", billed)
                : est == null ? "" : String.format(Locale.US, " The app's estimate is ₱%,.0f.", est);
        String period = shortDate(c.prevStart) + " – " + shortDate(c.start);

        String key;
        String title;
        if (today.equals(due)) {
            key = "bill_due_" + due;
            title = who + " is due today";
        } else if (today.equals(due.plusDays(1))) {
            key = "bill_over_" + due;
            title = who + " was due yesterday";
        } else if (!today.isBefore(due.minusDays(s.remindDaysBefore)) && today.isBefore(due)) {
            key = "bill_soon_" + due;
            long daysLeft = due.toEpochDay() - today.toEpochDay();
            title = who + " is due " + (daysLeft == 1 ? "tomorrow" : "in " + daysLeft + " days");
        } else {
            return out;
        }
        if (state.containsKey(key)) return out;
        state.put(key, (double) System.currentTimeMillis());
        out.add(new AlertChecker.Alert("bill_" + due, title,
                "Due " + nice(due) + " for " + period + "." + acct + amount
                        + " Open Solar Hub and tap Mark as paid once it's settled."));
        return out;
    }
}

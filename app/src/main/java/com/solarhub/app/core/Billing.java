package com.solarhub.app.core;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Billing-period figures (current and last PELCO II period) from the day-by-day ledger,
 * plus the bill due-date reminders.
 */
public final class Billing {
    private Billing() { }

    private static Double val(double[] sum) { return Double.isNaN(sum[0]) ? null : sum[0]; }

    private static Double add(Double a, Double b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + b;
    }

    /** Totals for [from, to] using the same meter choice as the live figures. */
    static Map<String, Object> period(Ledger l, Settings s, String meter, List<String> sources,
                                      LocalDate from, LocalDate to) {
        Double solar = null;
        boolean partial = false;
        Map<String, Object> missing = Json.map();
        for (String src : sources) {
            double[] pv = l.sum(src, Ledger.PV, from, to);
            solar = add(solar, val(pv));
            if (pv[1] > 0) partial = true;
            missing.put(src, pv[1]);
        }
        Double imp = null, exp = null;
        if (meter != null) {
            List<String> ms = new ArrayList<>();
            if (meter.equals("sum")) { ms.add(SourceReading.SEMS); ms.add(SourceReading.SOLIS); }
            else ms.add(meter);
            for (String m : ms) {
                double[] i = l.sum(m, Ledger.IMP, from, to);
                double[] e = l.sum(m, Ledger.EXP, from, to);
                imp = add(imp, val(i));
                exp = add(exp, val(e));
                if (i[1] > 0 || e[1] > 0) partial = true;
                missing.put(m + "Grid", Math.max(i[1], e[1]));
            }
        }
        Map<String, Object> m = Combiner.energy(solar, imp, exp, s, partial, true);
        m.put("start", from.toString());
        m.put("last", to.toString());
        m.put("missingDays", missing);
        return m;
    }

    /**
     * @param sources portals that are set up (their PV counts toward solar)
     * @param meter   "sems", "solis", "sum" or null, as chosen for the live figures
     */
    public static void addTo(Map<String, Object> combined, Ledger l, Settings s, String meter,
                             List<String> sources, LocalDate today) {
        BillingCycle c = BillingCycle.of(s.readingDay, s.dueDay, today);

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

        Map<String, Object> last = period(l, s, meter, sources, c.prevStart, c.start.minusDays(1));
        last.put("end", c.start.toString());
        last.put("days", (double) c.prevDays());
        last.put("dueDate", c.lastDue.toString());
        last.put("status", status(s, c.lastDue, today));

        combined.put("bill", bill);
        combined.put("lastBill", last);
        combined.put("account", Json.map("alias", s.accountAlias, "number", s.accountNumber));
    }

    /** "paid", "untracked" (due before the app was set up), "due" or "overdue". */
    static String status(Settings s, LocalDate due, LocalDate today) {
        if (due.toString().equals(s.paidDueDate)) return "paid";
        if (s.billTrackingSince != null && due.toString().compareTo(s.billTrackingSince) < 0) return "untracked";
        return today.isAfter(due) ? "overdue" : "due";
    }

    static String nice(LocalDate d) {
        return d.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US) + ", "
                + d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US) + " " + d.getDayOfMonth();
    }

    /** Bill reminders: a few days before, on the due date, and the day after if still unpaid. */
    public static List<AlertChecker.Alert> reminders(Settings s, Map<String, Object> combined, Map<String, Object> state,
                                                     LocalDate today, int hour) {
        List<AlertChecker.Alert> out = new ArrayList<>();
        if (!s.billReminders || hour < 8) return out;
        BillingCycle c = BillingCycle.of(s.readingDay, s.dueDay, today);
        LocalDate due = c.lastDue;
        String st = status(s, due, today);
        if (st.equals("paid") || st.equals("untracked")) return out;

        String who = s.accountAlias == null || s.accountAlias.isEmpty() ? "Your PELCO II bill" : s.accountAlias + "'s PELCO II bill";
        String acct = s.accountNumber == null || s.accountNumber.isEmpty() ? "" : " Account " + s.accountNumber + ".";
        Map<String, Object> last = Json.obj(combined, "lastBill");
        Double est = Json.num(last, "billEstimatePhp");
        String estText = est == null ? "" : String.format(Locale.US, " The app's estimate is ₱%,.0f.", est);
        String period = nice(c.prevStart) + " – " + nice(c.start.minusDays(1));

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
                "Due " + nice(due) + " for " + period + "." + acct + estText
                        + " Open Solar Hub and tap Mark as paid once it's settled."));
        return out;
    }
}

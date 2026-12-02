package com.solarhub.app.core;

import java.time.LocalDate;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;

/**
 * PELCO II billing periods. A period runs from one meter reading to the next, and PELCO II
 * writes it as both dates: a reading on Nov 13 closes "Oct 13 – Nov 13" (31 days) and opens
 * "Nov 13 – Dec 13". For day-by-day totals the reading day counts toward the period it opens.
 *
 * Reading dates come from, in order of trust: readings the user logged from a bill, the
 * optional start/end dates in Settings, and otherwise the usual reading day of the month.
 */
public final class BillingCycle {
    public final LocalDate start;        // reading that opened the current period
    public final LocalDate end;          // next reading (closes the current period)
    public final LocalDate prevStart;    // reading that opened the last completed period
    public final LocalDate lastDue;      // due date of the bill for the last completed period
    public final LocalDate nextDue;      // due date of the bill for the current period
    private final NavigableSet<LocalDate> anchors;
    private final int readingDay;

    private BillingCycle(LocalDate start, LocalDate end, LocalDate prevStart, LocalDate lastDue, LocalDate nextDue,
                         NavigableSet<LocalDate> anchors, int readingDay) {
        this.start = start;
        this.end = end;
        this.prevStart = prevStart;
        this.lastDue = lastDue;
        this.nextDue = nextDue;
        this.anchors = anchors;
        this.readingDay = readingDay;
    }

    /** The given day in a month, pulled back to the month's last day when needed (e.g. 31 in Feb). */
    static LocalDate onDay(int year, int month, int day) {
        LocalDate first = LocalDate.of(year, month, 1);
        return first.withDayOfMonth(Math.min(day, first.lengthOfMonth()));
    }

    /** First date after {@code readingDate} that falls on {@code dueDay}. */
    static LocalDate dueAfter(LocalDate readingDate, int dueDay) {
        LocalDate d = onDay(readingDate.getYear(), readingDate.getMonthValue(), dueDay);
        if (!d.isAfter(readingDate)) {
            LocalDate next = readingDate.plusMonths(1);
            d = onDay(next.getYear(), next.getMonthValue(), dueDay);
        }
        return d;
    }

    static LocalDate autoNext(LocalDate d, int readingDay) {
        LocalDate m = d.plusMonths(1);
        LocalDate n = onDay(m.getYear(), m.getMonthValue(), readingDay);
        if (n.toEpochDay() - d.toEpochDay() < 20) {
            LocalDate m2 = d.plusMonths(2);
            n = onDay(m2.getYear(), m2.getMonthValue(), readingDay);
        }
        return n;
    }

    static LocalDate autoPrev(LocalDate d, int readingDay) {
        LocalDate m = d.minusMonths(1);
        LocalDate p = onDay(m.getYear(), m.getMonthValue(), readingDay);
        if (d.toEpochDay() - p.toEpochDay() < 20) {
            LocalDate m2 = d.minusMonths(2);
            p = onDay(m2.getYear(), m2.getMonthValue(), readingDay);
        }
        return p;
    }

    /** The reading after {@code d}: a known reading date within ~2 months, else the usual day. */
    public LocalDate next(LocalDate d) { return next(anchors, d, readingDay); }

    /** The reading before {@code d}. */
    public LocalDate prev(LocalDate d) { return prev(anchors, d, readingDay); }

    static LocalDate next(NavigableSet<LocalDate> anchors, LocalDate d, int readingDay) {
        LocalDate a = anchors.higher(d);
        if (a != null && a.toEpochDay() - d.toEpochDay() <= 62) return a;
        return autoNext(d, readingDay);
    }

    static LocalDate prev(NavigableSet<LocalDate> anchors, LocalDate d, int readingDay) {
        LocalDate a = anchors.lower(d);
        if (a != null && d.toEpochDay() - a.toEpochDay() <= 62) return a;
        return autoPrev(d, readingDay);
    }

    /** Usual reading day only (no logged readings or overrides). */
    public static BillingCycle of(int readingDay, int dueDay, LocalDate today) {
        return resolve(readingDay, dueDay, today, new TreeSet<LocalDate>(), null);
    }

    /**
     * @param anchors      known reading dates (logged PELCO II readings and the Settings overrides)
     * @param dueOverrides due dates printed on bills, keyed by the reading that closed the period
     */
    public static BillingCycle resolve(int readingDay, int dueDay, LocalDate today,
                                       NavigableSet<LocalDate> anchors, Map<LocalDate, LocalDate> dueOverrides) {
        readingDay = Math.max(1, Math.min(31, readingDay));
        dueDay = Math.max(1, Math.min(31, dueDay));
        LocalDate start;
        LocalDate known = anchors.floor(today);
        if (known != null && today.toEpochDay() - known.toEpochDay() <= 400) {
            start = known;
        } else {
            LocalDate thisMonth = onDay(today.getYear(), today.getMonthValue(), readingDay);
            if (!today.isBefore(thisMonth)) {
                start = thisMonth;
            } else {
                LocalDate p = today.minusMonths(1);
                start = onDay(p.getYear(), p.getMonthValue(), readingDay);
            }
        }
        for (int guard = 0; guard < 40 && !next(anchors, start, readingDay).isAfter(today); guard++) {
            start = next(anchors, start, readingDay);
        }
        LocalDate end = next(anchors, start, readingDay);
        LocalDate prevStart = prev(anchors, start, readingDay);
        LocalDate lastDue = dueOverrides != null && dueOverrides.get(start) != null ? dueOverrides.get(start) : dueAfter(start, dueDay);
        LocalDate nextDue = dueOverrides != null && dueOverrides.get(end) != null ? dueOverrides.get(end) : dueAfter(end, dueDay);
        return new BillingCycle(start, end, prevStart, lastDue, nextDue, anchors, readingDay);
    }

    /** Builds the cycle from the user's settings and logged readings. */
    public static BillingCycle from(Settings s, MeterLog log, LocalDate today) {
        TreeSet<LocalDate> anchors = new TreeSet<>();
        java.util.HashMap<LocalDate, LocalDate> dues = new java.util.HashMap<>();
        if (log != null) {
            for (MeterLog.Entry e : log.entries) {
                if (!e.pelco) continue;
                LocalDate d = LocalDate.parse(e.date);
                anchors.add(d);
                if (e.dueDate != null) dues.put(d, LocalDate.parse(e.dueDate));
            }
        }
        if (s.periodStart != null) anchors.add(LocalDate.parse(s.periodStart));
        if (s.periodEnd != null) anchors.add(LocalDate.parse(s.periodEnd));
        return resolve(s.readingDay, s.dueDay, today, anchors, dues);
    }

    public int days() { return (int) (end.toEpochDay() - start.toEpochDay()); }

    public int prevDays() { return (int) (start.toEpochDay() - prevStart.toEpochDay()); }

    /** Days of the current period so far, counting today. */
    public int daysElapsed(LocalDate today) { return (int) (today.toEpochDay() - start.toEpochDay()) + 1; }
}

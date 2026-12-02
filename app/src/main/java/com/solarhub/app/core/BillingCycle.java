package com.solarhub.app.core;

import java.time.LocalDate;

/**
 * PELCO II billing dates worked out from two days of the month:
 * the meter reading day (cut-off) and the payment due day.
 *
 * With reading day 13 and due day 22:
 *   current period  Nov 13 .. Dec 12 (the bill for it is read on Dec 13)
 *   last period     Oct 13 .. Nov 12, due Nov 22
 */
public final class BillingCycle {
    public final LocalDate start;        // first day of the current period
    public final LocalDate end;          // next reading date (exclusive end)
    public final LocalDate prevStart;    // first day of the last completed period
    public final LocalDate lastDue;      // due date of the bill for the last completed period
    public final LocalDate nextDue;      // due date of the bill for the current period

    private BillingCycle(LocalDate start, LocalDate end, LocalDate prevStart, LocalDate lastDue, LocalDate nextDue) {
        this.start = start;
        this.end = end;
        this.prevStart = prevStart;
        this.lastDue = lastDue;
        this.nextDue = nextDue;
    }

    /** The reading day in a given month, pulled back to the month's last day when needed (e.g. 31 in Feb). */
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

    public static BillingCycle of(int readingDay, int dueDay, LocalDate today) {
        readingDay = Math.max(1, Math.min(31, readingDay));
        dueDay = Math.max(1, Math.min(31, dueDay));
        LocalDate thisMonth = onDay(today.getYear(), today.getMonthValue(), readingDay);
        LocalDate start;
        if (!today.isBefore(thisMonth)) {
            start = thisMonth;
        } else {
            LocalDate p = today.minusMonths(1);
            start = onDay(p.getYear(), p.getMonthValue(), readingDay);
        }
        LocalDate n = start.plusMonths(1);
        LocalDate end = onDay(n.getYear(), n.getMonthValue(), readingDay);
        LocalDate p = start.minusMonths(1);
        LocalDate prevStart = onDay(p.getYear(), p.getMonthValue(), readingDay);
        return new BillingCycle(start, end, prevStart, dueAfter(start, dueDay), dueAfter(end, dueDay));
    }

    public int days() { return (int) (end.toEpochDay() - start.toEpochDay()); }

    public int prevDays() { return (int) (start.toEpochDay() - prevStart.toEpochDay()); }

    /** Days of the current period that have started, counting today. */
    public int daysElapsed(LocalDate today) { return (int) (today.toEpochDay() - start.toEpochDay()) + 1; }
}

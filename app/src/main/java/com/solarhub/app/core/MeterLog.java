package com.solarhub.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Meter readings the user types in: PELCO II's readings from each bill (which also mark where
 * billing periods start and end) and the user's own readings of the meter in between.
 */
public class MeterLog {
    public static class Entry {
        public String id;
        public String date;        // yyyy-MM-dd
        public boolean pelco;      // PELCO II's reading for a bill (starts a new billing period)
        public Double register;    // number shown on the meter, kWh
        public Double kwhUsed;     // kWh used, as printed on the bill
        public Double amountPhp;   // bill amount
        public String dueDate;     // yyyy-MM-dd
        public String note;

        public Map<String, Object> toMap() {
            return Json.map("id", id, "date", date, "pelco", pelco, "register", register, "kwhUsed", kwhUsed,
                    "amountPhp", amountPhp, "dueDate", dueDate, "note", note);
        }

        public static Entry fromMap(Object m) {
            String date = Json.str(m, "date");
            if (date == null || !date.matches("\\d{4}-\\d{2}-\\d{2}")) return null;
            Entry e = new Entry();
            e.id = Json.str(m, "id");
            if (e.id == null || e.id.isEmpty()) e.id = date + "-" + System.nanoTime();
            e.date = date;
            e.pelco = !Boolean.FALSE.equals(Json.get(m, "pelco"));
            e.register = positive(Json.num(m, "register"));
            e.kwhUsed = positive(Json.num(m, "kwhUsed"));
            e.amountPhp = positive(Json.num(m, "amountPhp"));
            String due = Json.str(m, "dueDate");
            e.dueDate = due != null && due.matches("\\d{4}-\\d{2}-\\d{2}") ? due : null;
            String note = Json.str(m, "note");
            e.note = note == null ? null : (note.length() > 120 ? note.substring(0, 120) : note);
            return e;
        }

        private static Double positive(Double v) { return v == null || v < 0 ? null : v; }
    }

    public final List<Entry> entries = new ArrayList<>();

    private void sort() {
        Collections.sort(entries, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                int c = a.date.compareTo(b.date);
                if (c != 0) return c;
                return Boolean.compare(!a.pelco, !b.pelco); // PELCO reading first on the same day
            }
        });
    }

    /** Adds or replaces (same id) an entry. */
    public void put(Entry e) {
        remove(e.id);
        entries.add(e);
        sort();
    }

    public void remove(String id) {
        for (int i = entries.size() - 1; i >= 0; i--) if (entries.get(i).id.equals(id)) entries.remove(i);
    }

    /** Dates of PELCO II readings: the billing period boundaries the user has confirmed. */
    public TreeSet<String> pelcoDates() {
        TreeSet<String> s = new TreeSet<>();
        for (Entry e : entries) if (e.pelco) s.add(e.date);
        return s;
    }

    public Entry pelcoOn(String date) {
        for (Entry e : entries) if (e.pelco && e.date.equals(date)) return e;
        return null;
    }

    /** Adds entries from another log that this one does not have (same date and kind). */
    public int merge(MeterLog other) {
        int added = 0;
        for (Entry o : other.entries) {
            boolean have = false;
            for (Entry e : entries) if (e.date.equals(o.date) && e.pelco == o.pelco) { have = true; break; }
            if (!have) { entries.add(o); added++; }
        }
        sort();
        return added;
    }

    public List<Object> toList() {
        List<Object> l = new ArrayList<>();
        for (Entry e : entries) l.add(e.toMap());
        return l;
    }

    public static MeterLog fromList(Object o) {
        MeterLog log = new MeterLog();
        if (o instanceof List) {
            for (Object x : (List<?>) o) {
                Entry e = Entry.fromMap(x);
                if (e != null) log.entries.add(e);
            }
        }
        log.sort();
        return log;
    }
}

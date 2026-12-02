package com.solarhub.app.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Diagnostics log the user can copy and send for troubleshooting.
 * Everything written here is passed through redact(), so tokens, passwords,
 * e-mail addresses and long ids never end up in a report.
 */
public final class Diag {
    private static final int MAX = 300;
    private static final List<String> lines = new ArrayList<>();
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(\"(?:token|pwd|password|uid|uuid|account|email|mobile|userName|userEmail|address|sn|serialNumber|"
                    + "latitude|longitude|googleAddress|phone)\"\\s*:\\s*)\"[^\"]*\"",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LONG_ID = Pattern.compile("\\b\\d{12,}\\b");
    private static final Pattern HEX = Pattern.compile("\\b[0-9a-fA-F]{24,}\\b");

    private Diag() { }

    public static String redact(String s) {
        if (s == null) return "";
        String t = SECRET_FIELD.matcher(s).replaceAll("$1\"***\"");
        t = EMAIL.matcher(t).replaceAll("***@***");
        t = LONG_ID.matcher(t).replaceAll("<id>");
        t = HEX.matcher(t).replaceAll("<hex>");
        return t;
    }

    public static synchronized void log(String tag, String msg) {
        String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
        lines.add(ts + " [" + tag + "] " + redact(msg));
        while (lines.size() > MAX) lines.remove(0);
    }

    /** A short, redacted preview of a server answer. */
    public static String preview(String body) {
        if (body == null) return "(no body)";
        String r = redact(body.replaceAll("\\s+", " "));
        return r.length() > 400 ? r.substring(0, 400) + "…" : r;
    }

    public static synchronized List<String> snapshot() { return new ArrayList<>(lines); }

    public static synchronized void restore(List<String> saved) {
        lines.clear();
        if (saved != null) lines.addAll(saved);
    }
}

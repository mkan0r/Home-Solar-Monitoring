package com.solarhub.app;

import android.content.Context;
import android.net.Uri;

import com.solarhub.app.core.Backup;
import com.solarhub.app.core.Diag;
import com.solarhub.app.core.Ledger;
import com.solarhub.app.core.MeterLog;
import com.solarhub.app.core.Settings;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reads and writes the backup file through Android's document picker, so the file can live
 * anywhere the phone can save to, including Google Drive.
 */
final class BackupIO {
    static final String FILE_NAME = "SolarHub-backup.json";
    private static final long AUTO_EVERY_MS = 20L * 3600_000L;

    private BackupIO() { }

    static String content(Store st) {
        return Backup.build(st.settings(), st.semsEmail(), st.solisEmail(), st.solisKeyId(),
                st.meterLog(), st.ledger(), st.outageLog(), System.currentTimeMillis());
    }

    /** Writes the backup to the file the user picked. Call off the main thread. */
    static void write(Context ctx, Uri uri) throws IOException {
        byte[] bytes = content(new Store(ctx)).getBytes(StandardCharsets.UTF_8);
        OutputStream os;
        try {
            os = ctx.getContentResolver().openOutputStream(uri, "wt");
        } catch (Exception e) {
            os = null;
        }
        if (os == null) os = ctx.getContentResolver().openOutputStream(uri, "w");
        if (os == null) throw new IOException("The backup file could not be opened");
        try {
            os.write(bytes);
            os.flush();
        } finally {
            os.close();
        }
    }

    static String read(Context ctx, Uri uri) throws IOException {
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("The file could not be opened");
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 20_000_000) throw new IOException("The file is too large to be a Solar Hub backup");
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    /**
     * Merges a backup into this phone: settings come from the file, readings and history are
     * added where this phone has none, and e-mail addresses fill empty fields only.
     * @return a short summary for the user
     */
    static String restore(Context ctx, Uri uri) throws IOException {
        Backup.Contents c = Backup.parse(read(ctx, uri));
        Store st = new Store(ctx);
        Settings mine = st.settings();
        Settings s = c.settings;
        if (s.solisStationId == null) {
            s.solisStationId = mine.solisStationId;
            s.solisStationName = mine.solisStationName;
        }
        if (mine.billTrackingSince != null && (s.billTrackingSince == null || mine.billTrackingSince.compareTo(s.billTrackingSince) < 0)) {
            s.billTrackingSince = mine.billTrackingSince;
        }
        for (String d : mine.paidDueDates) if (!s.paidDueDates.contains(d)) s.paidDueDates.add(d);
        st.saveSettings(s);

        if (st.semsEmail().isEmpty() && c.semsEmail != null && !c.semsEmail.isEmpty()) st.saveSems(c.semsEmail, null);
        if (st.solisEmail().isEmpty() && c.solisEmail != null && !c.solisEmail.isEmpty()) st.saveSolis(c.solisEmail, null);

        MeterLog log = st.meterLog();
        int readings = log.merge(c.log);
        st.saveMeterLog(log);

        Ledger ledger = st.ledger();
        int days = ledger.merge(c.ledger);
        st.saveLedger(ledger);

        java.util.List<Object> outages = st.outageLog();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Object o : outages) have.add(com.solarhub.app.core.Json.str(o, "startMs"));
        for (Object o : c.outages) if (have.add(com.solarhub.app.core.Json.str(o, "startMs"))) outages.add(o);
        java.util.Collections.sort(outages, new java.util.Comparator<Object>() {
            @Override public int compare(Object a, Object b) {
                Double x = com.solarhub.app.core.Json.num(a, "startMs"), y = com.solarhub.app.core.Json.num(b, "startMs");
                return Double.compare(x == null ? 0 : x, y == null ? 0 : y);
            }
        });
        st.saveOutageLog(outages);
        Diag.log("Backup", "restored: " + readings + " reading(s), " + days + " day figure(s) added");
        return "Restored settings, " + readings + " reading" + (readings == 1 ? "" : "s") + " and the day-by-day history."
                + (st.semsPassword() == null || (st.solisPassword() == null && !st.hasSolisApiKey())
                ? " Enter your portal passwords in Settings." : "");
    }

    /** Rewrites the chosen backup file about once a day, if the user turned that on. Call off the main thread. */
    static void autoBackupIfDue(Context ctx) {
        Store st = new Store(ctx);
        if (!st.settings().autoBackup || st.backupUri().isEmpty()) return;
        if (System.currentTimeMillis() - st.lastBackupMs() < AUTO_EVERY_MS) return;
        try {
            write(ctx, Uri.parse(st.backupUri()));
            st.setBackupResult(System.currentTimeMillis(), null);
            Diag.log("Backup", "daily backup written");
        } catch (Exception e) {
            st.setBackupResult(0, "The daily backup could not be saved (" + e.getClass().getSimpleName() + "). Choose the file again in Settings.");
            Diag.log("Backup", "daily backup failed: " + e);
        }
    }
}

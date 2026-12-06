package com.solarhub.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.solarhub.app.core.Diag;
import com.solarhub.app.core.Json;
import com.solarhub.app.core.SemsPlusClient;
import com.solarhub.app.core.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Everything the app keeps on the phone. Secrets go through SecureStore. */
final class Store {
    private static final String PREFS = "solarhub";
    private final SharedPreferences p;

    Store(Context c) {
        p = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- credentials

    String semsEmail() { return p.getString("sems_email", ""); }
    String semsPassword() { return SecureStore.decrypt(p.getString("sems_pwd", null)); }
    String solisEmail() { return p.getString("solis_email", ""); }
    String solisPassword() { return SecureStore.decrypt(p.getString("solis_pwd", null)); }
    String solisKeyId() { return p.getString("solis_key_id", ""); }
    String solisKeySecret() { return SecureStore.decrypt(p.getString("solis_key_secret", null)); }

    boolean hasSolisApiKey() {
        String s = solisKeySecret();
        return !solisKeyId().isEmpty() && s != null && !s.isEmpty();
    }

    void saveSems(String email, String password) {
        SharedPreferences.Editor e = p.edit().putString("sems_email", email == null ? "" : email.trim());
        if (password != null && !password.isEmpty()) e.putString("sems_pwd", SecureStore.encrypt(password));
        // a new account means a new session
        if (email != null && !email.trim().equals(semsEmail())) e.remove("sems_state");
        e.apply();
    }

    void saveSolis(String email, String password) {
        SharedPreferences.Editor e = p.edit().putString("solis_email", email == null ? "" : email.trim());
        if (password != null && !password.isEmpty()) e.putString("solis_pwd", SecureStore.encrypt(password));
        e.apply();
    }

    void saveSolisApi(String keyId, String secret) {
        SharedPreferences.Editor e = p.edit().putString("solis_key_id", keyId == null ? "" : keyId.trim());
        if (secret != null && !secret.isEmpty()) e.putString("solis_key_secret", SecureStore.encrypt(secret.trim()));
        if (keyId == null || keyId.trim().isEmpty()) e.remove("solis_key_secret");
        e.apply();
    }

    // ---------------------------------------------------------------- SolisCloud web session

    long solisLoginAtMs() { return p.getLong("solis_login_at", 0); }
    void setSolisLoginAtMs(long t) { p.edit().putLong("solis_login_at", t).apply(); }

    // ---------------------------------------------------------------- settings and state

    Settings settings() { return Settings.fromMap(Json.parseObject(p.getString("settings", "{}"))); }
    void saveSettings(Settings s) { p.edit().putString("settings", Json.stringify(s.toMap())).apply(); }

    SemsPlusClient.State semsState() {
        return SemsPlusClient.State.fromMap(Json.parseObject(p.getString("sems_state", "{}")));
    }
    void saveSemsState(SemsPlusClient.State s) { p.edit().putString("sems_state", Json.stringify(s.toMap())).apply(); }

    Map<String, Object> combined() { return Json.parseObject(p.getString("combined", "{}")); }
    void saveCombined(Map<String, Object> m) { p.edit().putString("combined", Json.stringify(m)).apply(); }

    Map<String, Object> alertState() { return Json.parseObject(p.getString("alert_state", "{}")); }
    void saveAlertState(Map<String, Object> m) { p.edit().putString("alert_state", Json.stringify(m)).apply(); }

    // ---------------------------------------------------------------- day-by-day history

    com.solarhub.app.core.Ledger ledger() {
        return com.solarhub.app.core.Ledger.fromMap(Json.parseObject(p.getString("ledger", "{}")));
    }
    void saveLedger(com.solarhub.app.core.Ledger l) { p.edit().putString("ledger", Json.stringify(l.toMap())).apply(); }

    long semsHistoryAtMs() { return p.getLong("sems_history_at", 0); }
    void setSemsHistoryAtMs(long t) { p.edit().putLong("sems_history_at", t).apply(); }
    String solisHistoryDay() { return p.getString("solis_history_day", ""); }
    void setSolisHistoryDay(String d) { p.edit().putString("solis_history_day", d).apply(); }
    long solisHistoryTryAtMs() { return p.getLong("solis_history_try", 0); }
    void setSolisHistoryTryAtMs(long t) { p.edit().putLong("solis_history_try", t).apply(); }

    String semsHistoryFrom() { return p.getString("sems_history_from", ""); }
    void setSemsHistoryFrom(String d) { p.edit().putString("sems_history_from", d).apply(); }
    /** null = not checked yet */
    Boolean semsPvTrusted() { return p.contains("sems_pv_trusted") ? p.getBoolean("sems_pv_trusted", false) : null; }
    void setSemsPvTrusted(boolean b) { p.edit().putBoolean("sems_pv_trusted", b).apply(); }
    int semsBackfillEmpty() { return (int) p.getLong("sems_backfill_empty", 0); }
    void setSemsBackfillEmpty(int n) { p.edit().putLong("sems_backfill_empty", n).apply(); }

    // ---------------------------------------------------------------- meter readings

    com.solarhub.app.core.MeterLog meterLog() {
        Object o;
        try { o = Json.parse(p.getString("meter_log", "[]")); } catch (RuntimeException e) { o = null; }
        return com.solarhub.app.core.MeterLog.fromList(o);
    }
    void saveMeterLog(com.solarhub.app.core.MeterLog l) { p.edit().putString("meter_log", Json.stringify(l.toList())).apply(); }

    // ---------------------------------------------------------------- outages and night pause

    Map<String, Object> outageState() { return Json.parseObject(p.getString("outage_state", "{}")); }
    void saveOutageState(Map<String, Object> m) { p.edit().putString("outage_state", Json.stringify(m)).apply(); }

    List<Object> outageLog() {
        Object o;
        try { o = Json.parse(p.getString("outage_log", "[]")); } catch (RuntimeException e) { o = null; }
        List<Object> l = new ArrayList<>();
        if (o instanceof List) l.addAll((List<?>) o);
        return l;
    }
    void saveOutageLog(List<Object> l) { p.edit().putString("outage_log", Json.stringify(l)).apply(); }

    long solisFetchedAtMs() { return p.getLong("solis_fetched_at", 0); }
    void setSolisFetchedAtMs(long t) { p.edit().putLong("solis_fetched_at", t).apply(); }

    // ---------------------------------------------------------------- backup file

    String backupUri() { return p.getString("backup_uri", ""); }
    void setBackupUri(String u) { p.edit().putString("backup_uri", u).apply(); }
    long lastBackupMs() { return p.getLong("backup_at", 0); }
    String lastBackupError() { return p.getString("backup_error", ""); }
    void setBackupResult(long at, String error) {
        SharedPreferences.Editor e = p.edit().putString("backup_error", error == null ? "" : error);
        if (error == null) e.putLong("backup_at", at);
        e.apply();
    }

    void saveDiag() { p.edit().putString("diag", Json.stringify(Diag.snapshot())).apply(); }

    void loadDiag() {
        Object o;
        try { o = Json.parse(p.getString("diag", "[]")); } catch (RuntimeException e) { o = null; }
        List<String> lines = new ArrayList<>();
        if (o instanceof List) for (Object x : (List<?>) o) if (x != null) lines.add(x.toString());
        Diag.restore(lines);
    }
}

package com.solarhub.app.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a GoodWe station through the same web endpoints the SEMS+ website
 * (semsplus.goodwe.com) uses: sign in with e-mail and password, then call the
 * regional gateway with the returned token and a per-request X-Signature.
 */
public class SemsPlusClient {
    public static final String DEFAULT_LOGIN_HOST = "https://semsplus.goodwe.com";
    public static final String FALLBACK_API = "https://eu-gateway.semsportal.com/web/sems";
    private static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final long TOKEN_LIFETIME_MS = 5L * 3600_000L;
    private static final long DEVICE_CACHE_MS = 12L * 3600_000L;

    /** Session data kept between refreshes so we do not sign in every time. */
    public static class State {
        public String tokenJson;
        public String apiBase;
        public long tokenTimeMs;
        public String stationId;
        public String stationName;
        public List<String> inverterSns = new ArrayList<>();
        public List<String> meterSns = new ArrayList<>();
        public long devicesTimeMs;
        public String account; // which account the cached session belongs to

        public Map<String, Object> toMap() {
            return Json.map("tokenJson", tokenJson, "apiBase", apiBase, "tokenTimeMs", (double) tokenTimeMs,
                    "stationId", stationId, "stationName", stationName,
                    "inverterSns", new ArrayList<Object>(inverterSns), "meterSns", new ArrayList<Object>(meterSns),
                    "devicesTimeMs", (double) devicesTimeMs, "account", account);
        }

        public static State fromMap(Map<String, Object> m) {
            State s = new State();
            if (m == null) return s;
            s.tokenJson = Json.str(m, "tokenJson");
            s.apiBase = Json.str(m, "apiBase");
            Double t = Json.num(m, "tokenTimeMs");
            s.tokenTimeMs = t == null ? 0 : t.longValue();
            s.stationId = Json.str(m, "stationId");
            s.stationName = Json.str(m, "stationName");
            List<Object> inv = Json.arr(m, "inverterSns");
            if (inv != null) for (Object o : inv) if (o != null) s.inverterSns.add(o.toString());
            List<Object> met = Json.arr(m, "meterSns");
            if (met != null) for (Object o : met) if (o != null) s.meterSns.add(o.toString());
            Double d = Json.num(m, "devicesTimeMs");
            s.devicesTimeMs = d == null ? 0 : d.longValue();
            s.account = Json.str(m, "account");
            return s;
        }
    }

    public static class AuthException extends Exception {
        public AuthException(String m) { super(m); }
    }

    private static class ExpiredException extends Exception {
        ExpiredException(String m) { super(m); }
    }

    private final Http http;
    private final String loginHost;
    public State state;

    public SemsPlusClient(Http http, String loginHost, State state) {
        this.http = http;
        this.loginHost = loginHost == null ? DEFAULT_LOGIN_HOST : loginHost;
        this.state = state == null ? new State() : state;
    }

    // ------------------------------------------------------------ crypto helpers

    public static String encodePassword(String plain) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            String hex = hex(md.digest(plain.getBytes(StandardCharsets.UTF_8)));
            return Base64.getEncoder().encodeToString(hex.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String signature(String uid, String token, long epochMs) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String input = epochMs + "@" + (uid == null ? "" : uid) + "@" + (token == null ? "" : token);
            String hex = hex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
            return Base64.getEncoder().encodeToString((hex + "@" + epochMs).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    private static final String EMPTY_TOKEN =
            "{\"uid\":\"\",\"timestamp\":0,\"token\":\"\",\"client\":\"semsPlusWeb\",\"version\":\"\",\"language\":\"en\"}";

    private Map<String, String> headers(String tokenJson) {
        Map<String, Object> t = Json.parseObject(tokenJson);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json, text/plain, */*");
        h.put("User-Agent", UA);
        h.put("Origin", loginHost);
        h.put("Referer", loginHost + "/");
        h.put("token", tokenJson);
        h.put("X-Signature", signature(Json.str(t, "uid"), Json.str(t, "token"), System.currentTimeMillis()));
        h.put("neutral", "0");
        h.put("currentLang", "en");
        return h;
    }

    static boolean isSuccess(Map<String, Object> resp) {
        String c = Json.str(resp, resp.containsKey("code") ? "code" : "status");
        if (c == null) return false;
        return c.equals("00000") || c.equals("0") || c.equals("200");
    }

    static String describe(Map<String, Object> resp) {
        String code = Json.str(resp, "code");
        String msg = Json.str(resp, "description");
        if (msg == null || msg.equals("成功")) msg = Json.str(resp, "msg");
        if (msg == null) msg = Json.str(resp, "message");
        return (code == null ? "" : "code " + code + ": ") + (msg == null ? "no message" : msg);
    }

    static boolean isAuthExpired(Map<String, Object> resp) {
        String code = Json.str(resp, "code");
        return "C0602".equals(code) || "100002".equals(code) || "C0601".equals(code) || "401".equals(code);
    }

    // ------------------------------------------------------------ login

    public void login(String email, String password) throws Exception {
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("User-Agent", UA);
            http.get(loginHost, h);
        } catch (Exception e) {
            Diag.log("SEMS+", "homepage visit failed (continuing): " + e.getMessage());
        }
        Map<String, Object> body = Json.map(
                "account", email,
                "pwd", encodePassword(password),
                "agreement", 1.0,
                "isChinese", false,
                "isLocal", false);
        Map<String, String> h = headers(EMPTY_TOKEN);
        h.put("Token", EMPTY_TOKEN);
        h.remove("token");
        String url = loginHost + "/web/sems/sems-user/api/v1/auth/cross-login";
        Http.Response r = http.post(url, h, Json.stringify(body));
        Diag.log("SEMS+", "login HTTP " + r.code + " " + Diag.preview(r.body));
        Map<String, Object> resp = Json.parseObject(r.body);
        if (r.code >= 400 && resp.isEmpty()) throw new Exception("SEMS+ sign-in failed (HTTP " + r.code + ")");
        if (!isSuccess(resp)) throw new AuthException("SEMS+ refused the sign-in (" + describe(resp) + ")");
        Map<String, Object> data = Json.obj(resp, "data");
        if (data == null || Json.str(data, "token") == null) throw new AuthException("SEMS+ sign-in returned no token");
        String api = Json.str(data, "api");
        if (api == null || !(api.startsWith("https://") || api.startsWith("http://127.0.0.1"))) {
            Diag.log("SEMS+", "no regional api in login answer, using fallback");
            api = FALLBACK_API;
        }
        // Keep the fields the website sends back in its token header.
        Map<String, Object> token = new LinkedHashMap<>();
        token.put("uid", data.get("uid"));
        token.put("timestamp", data.get("timestamp"));
        token.put("token", data.get("token"));
        token.put("client", "semsPlusWeb");
        token.put("version", data.containsKey("version") ? data.get("version") : "");
        token.put("language", "en");
        state.tokenJson = Json.stringify(token);
        state.apiBase = api.endsWith("/") ? api.substring(0, api.length() - 1) : api;
        state.tokenTimeMs = System.currentTimeMillis();
        state.account = email;
        Diag.log("SEMS+", "signed in, region " + Json.str(data, "region") + ", gateway " + state.apiBase);
    }

    private void ensureLogin(String email, String password) throws Exception {
        boolean sameAccount = email != null && email.equals(state.account);
        if (state.tokenJson == null || state.apiBase == null || !sameAccount
                || System.currentTimeMillis() - state.tokenTimeMs > TOKEN_LIFETIME_MS) {
            if (!sameAccount) {
                state.stationId = null;
                state.inverterSns.clear();
                state.meterSns.clear();
                state.devicesTimeMs = 0;
            }
            login(email, password);
        }
    }

    // ------------------------------------------------------------ calls

    private Map<String, Object> call(String method, String path, Object body) throws Exception {
        String url = state.apiBase + path;
        Http.Response r = "GET".equals(method)
                ? http.get(url, headers(state.tokenJson))
                : http.post(url, headers(state.tokenJson), body == null ? "{}" : Json.stringify(body));
        String shortPath = path.replaceAll("\\?.*", "");
        Map<String, Object> resp = Json.parseObject(r.body);
        if (r.code == 401 || isAuthExpired(resp)) {
            Diag.log("SEMS+", shortPath + " -> session expired (" + describe(resp) + ")");
            throw new ExpiredException(describe(resp));
        }
        if (r.code >= 400 || !isSuccess(resp)) {
            Diag.log("SEMS+", shortPath + " -> HTTP " + r.code + " " + Diag.preview(r.body));
            throw new Exception("SEMS+ " + shortPath + " failed (HTTP " + r.code + ", " + describe(resp) + ")");
        }
        Diag.log("SEMS+", shortPath + " -> ok");
        return resp;
    }

    /** Runs one call, signing in again once if the session has expired. */
    private Map<String, Object> callAuthed(String email, String password, String method, String path, Object body)
            throws Exception {
        try {
            return call(method, path, body);
        } catch (ExpiredException e) {
            login(email, password);
            try {
                return call(method, path, body);
            } catch (ExpiredException again) {
                throw new AuthException("SEMS+ keeps ending the session (" + again.getMessage() + ")");
            }
        }
    }

    private void discoverStation(String email, String password) throws Exception {
        Map<String, Object> resp = callAuthed(email, password, "POST",
                "/sems-plant/api/portal/stations/page", Json.map("current", 1.0, "size", 50.0));
        List<Object> list = Json.arr(Json.obj(resp, "data"), "dataList");
        if (list == null || list.isEmpty()) {
            // Older web builds used a different listing endpoint.
            resp = callAuthed(email, password, "POST",
                    "/sems-plant/api/stations/simple-query", Json.map("pageIndex", 1.0, "pageSize", 50.0));
            list = Json.arr(Json.obj(resp, "data"), "dataList");
            if (list == null) list = Json.arr(Json.obj(resp, "data"), "list");
        }
        if (list == null || list.isEmpty()) throw new Exception("SEMS+ shows no power station on this account");
        Object first = list.get(0);
        state.stationId = Json.str(first, "id");
        state.stationName = Json.str(first, "name");
        Diag.log("SEMS+", "stations on account: " + list.size() + ", using the first one");
    }

    @SuppressWarnings("unchecked")
    private void discoverDevices(String email, String password) throws Exception {
        Map<String, Object> resp = callAuthed(email, password, "GET",
                "/sems-plant/api/stations/device/all-status?stationId=" + state.stationId, null);
        state.inverterSns.clear();
        state.meterSns.clear();
        List<Object> groups = Json.arr(Json.obj(resp, "data"), "deviceDetailList");
        if (groups != null) {
            for (Object g : groups) {
                String type = Json.str(g, "deviceType");
                List<Object> statusList = Json.arr(g, "statusDetailList");
                if (statusList == null) continue;
                for (Object st : statusList) {
                    List<Object> sns = Json.arr(st, "snList");
                    if (sns == null) continue;
                    for (Object sn : sns) {
                        if (sn == null) continue;
                        if ("INVERTER".equalsIgnoreCase(type)) state.inverterSns.add(sn.toString());
                        else if (type != null && type.toUpperCase(Locale.ROOT).contains("METER")) {
                            state.meterSns.add(sn.toString());
                        }
                    }
                }
            }
        }
        state.devicesTimeMs = System.currentTimeMillis();
        Diag.log("SEMS+", "devices: " + state.inverterSns.size() + " inverter(s), " + state.meterSns.size() + " meter(s)");
    }

    /** Flattens a telecounting answer into factor code -> value (kWh or W). */
    static Map<String, Double> factors(Map<String, Object> resp) {
        Map<String, Double> out = new LinkedHashMap<>();
        Object data = resp.get("data");
        if (!(data instanceof List)) return out;
        for (Object group : (List<?>) data) {
            List<Object> fs = Json.arr(group, "factors");
            if (fs == null) continue;
            for (Object f : fs) {
                String code = Json.str(f, "code");
                Double v = Json.num(f, "data");
                if (code == null || v == null) continue;
                String unit = Json.str(f, "unit");
                if (unit != null) {
                    String u = unit.trim().toLowerCase(Locale.ROOT);
                    if (u.equals("kw")) v = v * 1000;          // powers in W
                    else if (u.equals("mw")) v = v * 1_000_000;
                    else if (u.equals("wh")) v = v / 1000;     // energies in kWh
                    else if (u.equals("mwh")) v = v * 1000;
                }
                out.put(code, v);
            }
        }
        return out;
    }

    static long parseLocalTime(String s) {
        if (s == null) return 0;
        String[] patterns = { "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm" };
        for (String p : patterns) {
            try {
                Date d = new SimpleDateFormat(p, Locale.US).parse(s);
                if (d != null) return d.getTime();
            } catch (ParseException ignored) { }
        }
        return 0;
    }

    private static Double kw(Map<String, Object> d, String key) {
        Double v = Json.num(d, key);
        return v == null ? null : v * 1000.0;
    }

    private static Double add(Double a, Double b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + b;
    }

    // ------------------------------------------------------------ main entry

    public SourceReading fetch(String email, String password) {
        SourceReading r = new SourceReading();
        r.source = SourceReading.SEMS;
        r.label = "SEMS+";
        r.fetchedAtMs = System.currentTimeMillis();
        if (email == null || email.isEmpty() || password == null || password.isEmpty()) {
            return SourceReading.failed(r.source, r.label, "Enter your SEMS+ e-mail and password in Settings", true);
        }
        try {
            ensureLogin(email, password);
            if (state.stationId == null) discoverStation(email, password);
            r.stationName = state.stationName;

            // Live power flow
            Map<String, Object> flowResp = callAuthed(email, password, "GET",
                    "/sems-plant/api/stations/flow?stationId=" + state.stationId, null);
            Map<String, Object> flow = Json.obj(flowResp, "data");
            if (flow == null) flow = new LinkedHashMap<>();
            Diag.log("SEMS+", "flow fields: pAc=" + Json.str(flow, "pAc") + " pSystem=" + Json.str(flow, "pSystem")
                    + " pThird=" + Json.str(flow, "pThird") + " pGrid=" + Json.str(flow, "pGrid")
                    + " pConsum=" + Json.str(flow, "pConsum") + " status=" + Json.str(flow, "status")
                    + " time=" + Json.str(flow, "refreshTime"));
            Double pAc = kw(flow, "pAc");
            r.pvW = pAc != null ? pAc : kw(flow, "pSystem");
            Double pGrid = kw(flow, "pGrid");
            r.gridW = pGrid == null ? null : -pGrid; // SEMS+: + export / - import
            r.loadReportedW = kw(flow, "pConsum");
            r.dataTimeMs = parseLocalTime(Json.str(flow, "refreshTime"));
            String status = Json.str(flow, "status");
            if ("1".equals(status)) r.status = "online";
            else if ("0".equals(status)) r.status = "waiting";
            else if ("-1".equals(status)) r.status = "offline";
            else if ("2".equals(status)) r.status = "alarm";
            if (r.stationName == null) r.stationName = Json.str(flow, "name");

            // Energy totals: per-device counters first, station statistics as a fallback
            boolean pvDone = false, gridDone = false;
            try {
                if (state.inverterSns.isEmpty() || System.currentTimeMillis() - state.devicesTimeMs > DEVICE_CACHE_MS) {
                    discoverDevices(email, password);
                }
                for (String sn : state.inverterSns) {
                    Map<String, Double> f = factors(callAuthed(email, password, "GET",
                            "/sems-plant/api/equipments/" + sn + "/telecounting?deviceType=INVERTER&pwId=" + state.stationId,
                            null));
                    if (f.containsKey("proPvStatsToday")) {
                        r.pvTodayKwh = add(r.pvTodayKwh, f.get("proPvStatsToday"));
                        r.pvMonthKwh = add(r.pvMonthKwh, f.get("proPvStatsMonth"));
                        pvDone = true;
                    }
                }
                for (String sn : state.meterSns) {
                    Map<String, Double> f = factors(callAuthed(email, password, "GET",
                            "/sems-plant/api/equipments/" + sn + "/telecounting?deviceType=SMART_METER&pwId=" + state.stationId,
                            null));
                    if (f.containsKey("proPurchaseStatsToday") || f.containsKey("proGridStatsToday")) {
                        r.importTodayKwh = add(r.importTodayKwh, f.get("proPurchaseStatsToday"));
                        r.exportTodayKwh = add(r.exportTodayKwh, f.get("proGridStatsToday"));
                        r.importMonthKwh = add(r.importMonthKwh, f.get("proPurchaseStatsMonth"));
                        r.exportMonthKwh = add(r.exportMonthKwh, f.get("proGridStatsMonth"));
                        gridDone = true;
                    }
                }
            } catch (AuthException e) {
                throw e;
            } catch (Exception e) {
                Diag.log("SEMS+", "device counters unavailable: " + e.getMessage());
            }

            // Station statistics fill any gaps the device counters left (and give the portal's own
            // consumption figure for the diagnostics page).
            if (!pvDone || (!gridDone && (pGrid != null || !state.meterSns.isEmpty()))) try {
                Map<String, Object> today = statistics(email, password, startOfDay(), endOfDay());
                r.loadTodayReportedKwh = Json.num(today, "proConsum");
                if (!pvDone) r.pvTodayKwh = Json.num(today, "production");
                if (!gridDone && (pGrid != null || Json.num(today, "proPurchase") != null)) {
                    r.importTodayKwh = Json.num(today, "proPurchase");
                    r.exportTodayKwh = Json.num(today, "proGrid");
                }
                Map<String, Object> month = statistics(email, password, startOfMonth(), endOfDay());
                r.loadMonthReportedKwh = Json.num(month, "proConsum");
                if (!pvDone) r.pvMonthKwh = Json.num(month, "production");
                if (!gridDone && (pGrid != null || Json.num(month, "proPurchase") != null)) {
                    r.importMonthKwh = Json.num(month, "proPurchase");
                    r.exportMonthKwh = Json.num(month, "proGrid");
                }
            } catch (AuthException e) {
                throw e;
            } catch (Exception e) {
                Diag.log("SEMS+", "statistics unavailable: " + e.getMessage());
            }

            r.ok = r.pvW != null || r.pvTodayKwh != null;
            if (!r.ok) r.error = "SEMS+ answered, but without power figures";
        } catch (AuthException e) {
            state.tokenJson = null;
            return SourceReading.failed(r.source, r.label, e.getMessage(), true);
        } catch (Exception e) {
            Diag.log("SEMS+", "refresh failed: " + e);
            String m = e.getMessage();
            return SourceReading.failed(r.source, r.label,
                    "Could not reach SEMS+" + (m == null ? "" : " (" + m + ")"), false);
        }
        return r;
    }

    /**
     * Day-by-day history between two dates (inclusive), for billing periods.
     * Returns item code -> (date -> kWh) for proSystemTotalStats (solar), proPurchaseStats
     * (bought) and proGridStats (sent out). The caller decides whether the solar series can
     * be trusted (see Refresher).
     */
    public Map<String, Map<String, Double>> history(String email, String password,
                                                   java.time.LocalDate from, java.time.LocalDate to) {
        // The portal is asked for at most a month at a time.
        Map<String, Map<String, Double>> out = new LinkedHashMap<>();
        for (java.time.LocalDate a = from; !a.isAfter(to); a = a.plusDays(31)) {
            java.time.LocalDate b = a.plusDays(30).isAfter(to) ? to : a.plusDays(30);
            Map<String, Map<String, Double>> part = historyChunk(email, password, a, b);
            for (Map.Entry<String, Map<String, Double>> e : part.entrySet()) {
                Map<String, Double> into = out.get(e.getKey());
                if (into == null) { into = new java.util.TreeMap<>(); out.put(e.getKey(), into); }
                into.putAll(e.getValue());
            }
        }
        return out;
    }

    private Map<String, Map<String, Double>> historyChunk(String email, String password,
                                                         java.time.LocalDate from, java.time.LocalDate to) {
        Map<String, Map<String, Double>> out = new LinkedHashMap<>();
        try {
            ensureLogin(email, password);
            if (state.stationId == null) discoverStation(email, password);
            List<Object> items = new ArrayList<>();
            items.add("proSystemTotalStats");
            items.add("proPurchaseStats");
            items.add("proGridStats");
            Map<String, Object> body = Json.map("stationId", state.stationId, "isReport", false,
                    "items", items, "dimension", "day",
                    "startTime", from + " 00:00:00", "endTime", to + " 23:59:59");
            Map<String, Object> resp = callAuthed(email, password, "POST", "/sems-plant/api/stations/statistics", body);
            List<Object> list = Json.arr(Json.obj(resp, "data"), "dataList");
            if (list == null) return out;
            for (Object item : list) {
                String code = Json.str(item, "item");
                List<Object> points = Json.arr(item, "statisticsList");
                if (code == null || points == null) continue;
                Map<String, Double> series = new LinkedHashMap<>();
                for (Object p : points) {
                    String date = Json.str(p, "date");
                    Double v = Json.num(p, "val");
                    if (date != null && date.matches("\\d{4}-\\d{2}-\\d{2}") && v != null) series.put(date, v);
                }
                out.put(code, series);
            }
            Diag.log("SEMS+", "history " + from + ".." + to + ": " + out.keySet());
        } catch (Exception e) {
            Diag.log("SEMS+", "history unavailable: " + e.getMessage());
        }
        return out;
    }

    private Map<String, Object> statistics(String email, String password, String start, String end) throws Exception {
        List<Object> items = new ArrayList<>();
        for (String s : new String[] { "proConsumStats", "proGridStats", "proPurchaseStats",
                "proSelfConsumStats", "proSystemTotalStats" }) items.add(s);
        Map<String, Object> body = Json.map("stationId", state.stationId, "isReport", false,
                "items", items, "dimension", "day", "startTime", start, "endTime", end);
        Map<String, Object> resp = callAuthed(email, password, "POST", "/sems-plant/api/stations/statistics", body);
        Map<String, Object> data = Json.obj(resp, "data");
        return data == null ? new LinkedHashMap<String, Object>() : data;
    }

    private static final String FMT = "yyyy-MM-dd HH:mm:ss";

    static String startOfDay() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0);
        return new SimpleDateFormat(FMT, Locale.US).format(c.getTime());
    }

    static String endOfDay() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 23); c.set(Calendar.MINUTE, 59); c.set(Calendar.SECOND, 59);
        return new SimpleDateFormat(FMT, Locale.US).format(c.getTime());
    }

    static String startOfMonth() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0);
        return new SimpleDateFormat(FMT, Locale.US).format(c.getTime());
    }
}

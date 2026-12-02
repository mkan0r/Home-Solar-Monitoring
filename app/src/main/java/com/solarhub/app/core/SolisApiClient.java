package com.solarhub.app.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Optional route for SolisCloud: the official monitoring API with a KeyId/KeySecret
 * (SolisCloud > Account > Basic Settings > API Management). Only used if the user
 * pastes a key in Settings; the default route is the in-app portal sign-in.
 */
public class SolisApiClient {
    public static final String DEFAULT_BASE = "https://www.soliscloud.com:13333";
    private final Http http;
    private final String base;
    private final String keyId;
    private final String keySecret;

    public SolisApiClient(Http http, String base, String keyId, String keySecret) {
        this.http = http;
        this.base = base == null ? DEFAULT_BASE : base;
        this.keyId = keyId;
        this.keySecret = keySecret;
    }

    static String contentMd5(String body) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        return Base64.getEncoder().encodeToString(md.digest(body.getBytes(StandardCharsets.UTF_8)));
    }

    static String gmtDate(Date d) {
        SimpleDateFormat f = new SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("GMT"));
        return f.format(d);
    }

    static String sign(String secret, String toSign) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        return Base64.getEncoder().encodeToString(mac.doFinal(toSign.getBytes(StandardCharsets.UTF_8)));
    }

    private Map<String, Object> post(String path, Map<String, Object> body) throws Exception {
        String json = Json.stringify(body);
        String md5 = contentMd5(json);
        String type = "application/json";
        String date = gmtDate(new Date());
        String auth = "API " + keyId + ":" + sign(keySecret, "POST\n" + md5 + "\n" + type + "\n" + date + "\n" + path);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", type);
        h.put("Content-MD5", md5);
        h.put("Date", date);
        h.put("Authorization", auth);
        Http.Response r = http.post(base + path, h, json);
        Map<String, Object> resp = Json.parseObject(r.body);
        String code = Json.str(resp, "code");
        if (r.code >= 400 || !(Boolean.TRUE.equals(resp.get("success")) || "0".equals(code))) {
            Diag.log("Solis API", path + " -> HTTP " + r.code + " " + Diag.preview(r.body));
            throw new Exception("SolisCloud API " + path + " failed (HTTP " + r.code + ", "
                    + (Json.str(resp, "msg") == null ? "no message" : Json.str(resp, "msg")) + ")");
        }
        Diag.log("Solis API", path + " -> ok");
        return resp;
    }

    public SourceReading fetch(String stationId) {
        try {
            String id = stationId;
            if (id == null || id.isEmpty()) {
                Map<String, Object> list = post("/v1/api/userStationList", Json.map("pageNo", 1.0, "pageSize", 20.0));
                List<String[]> st = SolisParser.stations(list);
                if (st.isEmpty()) throw new Exception("No plant found on this SolisCloud API key");
                id = st.get(0)[0];
            }
            SourceReading r = SolisParser.parse(post("/v1/api/stationDetail", Json.map("id", id)));
            Diag.log("Solis API", "live " + r.pvW + " W, grid " + r.gridW + " W");
            return r;
        } catch (Exception e) {
            return SourceReading.failed(SourceReading.SOLIS, "SolisCloud", e.getMessage(), false);
        }
    }
}

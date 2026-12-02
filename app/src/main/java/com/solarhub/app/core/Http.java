package com.solarhub.app.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal HTTP client on HttpURLConnection with a small per-instance cookie jar. */
public class Http {
    public static class Response {
        public int code;
        public String body;
        public Map<String, List<String>> headers;
    }

    private final Map<String, String> cookies = new LinkedHashMap<>();
    public int timeoutMs = 20_000;

    public Response get(String url, Map<String, String> headers) throws IOException {
        return send("GET", url, headers, null);
    }

    public Response post(String url, Map<String, String> headers, String body) throws IOException {
        return send("POST", url, headers, body);
    }

    public Response send(String method, String url, Map<String, String> headers, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            if (headers != null) {
                for (Map.Entry<String, String> h : headers.entrySet()) {
                    if (h.getValue() != null) c.setRequestProperty(h.getKey(), h.getValue());
                }
            }
            String cookieHeader = cookieHeader();
            if (!cookieHeader.isEmpty()) c.setRequestProperty("Cookie", cookieHeader);
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                OutputStream os = c.getOutputStream();
                try { os.write(bytes); } finally { os.close(); }
            }
            Response r = new Response();
            r.code = c.getResponseCode();
            r.headers = c.getHeaderFields();
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            r.body = in == null ? "" : readAll(in);
            storeCookies(r.headers);
            return r;
        } finally {
            c.disconnect();
        }
    }

    private String cookieHeader() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (b.length() > 0) b.append("; ");
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    private void storeCookies(Map<String, List<String>> headers) {
        if (headers == null) return;
        for (Map.Entry<String, List<String>> h : headers.entrySet()) {
            if (h.getKey() == null || !h.getKey().equalsIgnoreCase("Set-Cookie")) continue;
            for (String v : h.getValue()) {
                String first = v.split(";", 2)[0];
                int eq = first.indexOf('=');
                if (eq > 0) cookies.put(first.substring(0, eq).trim(), first.substring(eq + 1).trim());
            }
        }
    }

    public void clearCookies() { cookies.clear(); }

    static String readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}

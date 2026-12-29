package io.n2nlite;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Small HTTP client for the N2n Lite control plane (admin + quick join). */
public final class ApiClient {
    public static final String BASE_URL = "https://n2n.89.168.108.194.nip.io";
    private static final String PREFS = "cfg";

    private ApiClient() {
    }

    public static class ApiException extends Exception {
        public final int status;

        public ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public static JSONObject request(String method, String path, JSONObject body, String token)
            throws IOException, ApiException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(BASE_URL + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(data.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(data);
                }
            }
            int status = conn.getResponseCode();
            InputStream is = (status >= 200 && status < 300)
                    ? conn.getInputStream() : conn.getErrorStream();
            String text = readAll(is);
            JSONObject obj;
            if (text == null || text.trim().isEmpty()) {
                obj = new JSONObject();
            } else {
                try {
                    obj = new JSONObject(text);
                } catch (Exception e) {
                    throw new IOException("Sunucu yanıtı okunamadı (HTTP " + status + ")");
                }
            }
            if (status < 200 || status >= 300) {
                throw new ApiException(status, obj.optString("error", "HTTP " + status));
            }
            return obj;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        is.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public static String getOrCreateDeviceId(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String id = p.getString("device_id", "");
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            p.edit().putString("device_id", id).apply();
        }
        return id;
    }

    public static JSONObject allocate(String code, String deviceId, String name, String mac,
                                      String platform) throws IOException, ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("device_id", deviceId);
            body.put("name", name);
            body.put("mac", mac == null ? "" : mac);
            body.put("platform", platform == null ? "android" : platform);
        } catch (Exception ignored) {
        }
        String enc = URLEncoder.encode(code, "UTF-8");
        return request("POST", "/api/join/" + enc + "/allocate", body, null);
    }

    public static JSONObject login(String username, String password)
            throws IOException, ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username);
            body.put("password", password);
        } catch (Exception ignored) {
        }
        return request("POST", "/api/admin/login", body, null);
    }

    public static JSONObject getNetwork(String token) throws IOException, ApiException {
        return request("GET", "/api/admin/network", null, token);
    }

    public static JSONObject updateNetwork(String token, JSONObject body)
            throws IOException, ApiException {
        return request("PUT", "/api/admin/network", body, token);
    }

    public static JSONObject restartNetwork(String token) throws IOException, ApiException {
        return request("POST", "/api/admin/network/restart", new JSONObject(), token);
    }

    public static JSONObject getPeers(String token) throws IOException, ApiException {
        return request("GET", "/api/admin/peers", null, token);
    }

    public static JSONObject updatePeer(String token, long id, String name, String assignedIp)
            throws IOException, ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name);
            body.put("assigned_ip", assignedIp);
        } catch (Exception ignored) {
        }
        return request("PUT", "/api/admin/peers/" + id, body, token);
    }

    public static JSONObject deletePeer(String token, long id) throws IOException, ApiException {
        return request("DELETE", "/api/admin/peers/" + id, null, token);
    }

    public static JSONObject getHistory(String token, int limit)
            throws IOException, ApiException {
        return request("GET", "/api/admin/history?limit=" + limit, null, token);
    }

    public static JSONObject getErrors(String token, int limit)
            throws IOException, ApiException {
        return request("GET", "/api/admin/errors?limit=" + limit, null, token);
    }

    public static JSONObject changePassword(String token, String oldPassword, String newPassword)
            throws IOException, ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("old_password", oldPassword);
            body.put("new_password", newPassword);
        } catch (Exception ignored) {
        }
        return request("POST", "/api/admin/change-password", body, token);
    }

    public static JSONObject logout(String token) throws IOException, ApiException {
        return request("POST", "/api/admin/logout", new JSONObject(), token);
    }

    /** Fire-and-forget connection event reporting; never blocks VPN startup. */
    public static void sendEventAsync(final Context ctx, final String kind,
                                      final String message, final String detail) {
        if (ctx == null) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        final String deviceId = getOrCreateDeviceId(app);
        final String code = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("network_code", "");
        Thread t = new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("code", code == null ? "" : code);
                body.put("device_id", deviceId);
                body.put("kind", kind == null ? "info" : kind);
                body.put("message", message == null ? "" : message);
                body.put("detail", detail == null ? "" : detail);
                request("POST", "/api/events", body, null);
            } catch (Throwable ignored) {
            }
        }, "n2n-event");
        t.start();
    }
}

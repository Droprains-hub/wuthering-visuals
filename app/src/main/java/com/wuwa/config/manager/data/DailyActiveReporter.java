package com.wuwa.config.manager.data;

import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;

import com.wuwa.config.manager.BuildConfig;
import com.wuwa.config.manager.diagnostics.AppLogger;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/** Sends one privacy-preserving active-installation record per calendar day. */
public final class DailyActiveReporter {
    private static final String KEY_INSTALLATION_ID = "analytics_installation_id_v1";
    private static final String KEY_LAST_REPORTED_DATE = "analytics_last_reported_date_v1";
    private static final String SELECTED_PACKAGE_KEY = "selected_package";
    private static final String HASH_NAMESPACE = "wuwa-cfbp-analytics-v1:";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 5_000;
    private static final int MAX_ERROR_BYTES = 2_048;

    private final SharedPreferences preferences;
    private final String endpoint;

    public DailyActiveReporter(SharedPreferences preferences, String endpoint) {
        this.preferences = preferences;
        this.endpoint = endpoint == null ? "" : endpoint.trim();
    }

    public boolean isConfigured() {
        return !TextUtils.isEmpty(endpoint);
    }

    /**
     * Runs on a background thread. A date is committed only after the server accepts the event,
     * so a temporary network failure can be retried by a later announcement refresh.
     */
    public void reportIfNeeded() {
        if (!isConfigured()) return;
        String today = currentChinaDate();
        if (today.equals(preferences.getString(KEY_LAST_REPORTED_DATE, ""))) return;

        try {
            String installationId = getOrCreateInstallationId();
            JSONObject payload = new JSONObject();
            payload.put("protocol", 1);
            payload.put("install_hash", sha256Hex(HASH_NAMESPACE + installationId));
            payload.put("version_code", BuildConfig.VERSION_CODE);
            payload.put("version_name", BuildConfig.VERSION_NAME);
            payload.put("android_version", safeValue(Build.VERSION.RELEASE, 24));
            payload.put("brand", safeValue(Build.BRAND, 32).toLowerCase(Locale.ROOT));
            payload.put("game_server", selectedGameServer());
            post(payload.toString());
            preferences.edit().putString(KEY_LAST_REPORTED_DATE, today).apply();
            AppLogger.info("Analytics", "Daily anonymous active record accepted");
        } catch (Exception error) {
            // Statistics must never block announcements, updates, or normal app use.
            AppLogger.warn("Analytics", "Daily anonymous active record was not sent: "
                    + safeError(error));
        }
    }

    private String getOrCreateInstallationId() {
        String existing = preferences.getString(KEY_INSTALLATION_ID, "");
        if (!TextUtils.isEmpty(existing)) return existing;
        String generated = UUID.randomUUID().toString();
        preferences.edit().putString(KEY_INSTALLATION_ID, generated).commit();
        return generated;
    }

    private String selectedGameServer() {
        String packageName = preferences.getString(SELECTED_PACKAGE_KEY, "");
        if ("com.kurogame.mingchao".equals(packageName)) return "official";
        if ("com.kurogame.mingchao.bilibili".equals(packageName)) return "bilibili";
        if ("com.kurogame.wutheringwaves.global".equals(packageName)) return "global";
        return "none";
    }

    private void post(String json) throws Exception {
        URL url = new URL(endpoint);
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("Analytics endpoint must use HTTPS");
        }
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setUseCaches(false);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "WuwaCFBP-Analytics/"
                + BuildConfig.VERSION_CODE);
        connection.setFixedLengthStreamingMode(body.length);
        connection.setDoOutput(true);
        try {
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                String detail = readError(connection.getErrorStream());
                throw new IOException("Analytics service returned HTTP " + status
                        + (detail.isEmpty() ? "" : ": " + detail));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String currentChinaDate() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return format.format(new Date());
    }

    static String sha256Hex(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder output = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) output.append(String.format(Locale.ROOT, "%02x", item & 0xff));
        return output.toString();
    }

    private static String safeValue(String value, int maxLength) {
        if (value == null) return "unknown";
        String cleaned = value.trim();
        if (cleaned.isEmpty()) return "unknown";
        return cleaned.length() <= maxLength ? cleaned : cleaned.substring(0, maxLength);
    }

    private static String readError(InputStream input) {
        if (input == null) return "";
        try (InputStream closeable = input) {
            byte[] buffer = new byte[MAX_ERROR_BYTES];
            int read = closeable.read(buffer);
            return read <= 0 ? "" : new String(buffer, 0, read, StandardCharsets.UTF_8).trim();
        } catch (IOException ignored) {
            return "";
        }
    }

    private static String safeError(Exception error) {
        String message = error.getMessage();
        if (TextUtils.isEmpty(message)) return error.getClass().getSimpleName();
        return message.length() <= 180 ? message : message.substring(0, 180);
    }
}

package com.wuwa.config.manager.data;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Small HTTPS client for the announcement/update manifest. */
public final class RemoteNoticeRepository {
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 8_000;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final String CACHE_FILE_NAME = "remote_configuration.json";
    private static final String CACHE_META_FILE_NAME = "remote_configuration.meta.json";
    private static final String LEGACY_CACHE_FILE_NAME = "verified_remote_configuration.json";

    public enum Source {
        NETWORK,
        REVALIDATED_CACHE,
        STALE_CACHE
    }

    public static final class FetchResult {
        private final RemoteNoticePayload payload;
        private final Source source;
        private final long validatedAtMillis;
        @Nullable private final Exception networkFailure;

        FetchResult(RemoteNoticePayload payload, Source source, long validatedAtMillis,
                @Nullable Exception networkFailure) {
            this.payload = payload;
            this.source = source;
            this.validatedAtMillis = validatedAtMillis;
            this.networkFailure = networkFailure;
        }

        public RemoteNoticePayload getPayload() {
            return payload;
        }

        public Source getSource() {
            return source;
        }

        public long getValidatedAtMillis() {
            return validatedAtMillis;
        }

        @Nullable
        public Exception getNetworkFailure() {
            return networkFailure;
        }

        public boolean isNetworkConfirmed() {
            return source == Source.NETWORK || source == Source.REVALIDATED_CACHE;
        }

        public long getAgeMillis(long nowMillis) {
            if (validatedAtMillis <= 0L) return Long.MAX_VALUE;
            return Math.max(0L, nowMillis - validatedAtMillis);
        }
    }

    private static final class CacheMetadata {
        long validatedAtMillis;
        String etag = "";
        String lastModified = "";
    }

    private static final class NetworkResponse {
        final boolean notModified;
        final String body;
        final String etag;
        final String lastModified;

        NetworkResponse(boolean notModified, String body, String etag, String lastModified) {
            this.notModified = notModified;
            this.body = body;
            this.etag = etag == null ? "" : etag;
            this.lastModified = lastModified == null ? "" : lastModified;
        }
    }

    private final String endpoint;
    private final String fallbackEndpoint;
    private final File cacheFile;
    private final File metadataFile;
    private final File legacyCacheFile;

    public RemoteNoticeRepository(Context context, String endpoint) {
        this(context, endpoint, "");
    }

    public RemoteNoticeRepository(Context context, String endpoint, String fallbackEndpoint) {
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.fallbackEndpoint = fallbackEndpoint == null ? "" : fallbackEndpoint.trim();
        this.cacheFile = new File(context.getFilesDir(), CACHE_FILE_NAME);
        this.metadataFile = new File(context.getFilesDir(), CACHE_META_FILE_NAME);
        this.legacyCacheFile = new File(context.getFilesDir(), LEGACY_CACHE_FILE_NAME);
    }

    public boolean isConfigured() {
        return !TextUtils.isEmpty(endpoint);
    }

    /**
     * Always attempts a conditional network request first. When the network is unavailable,
     * the last valid manifest is returned as a clearly marked stale cache result.
     */
    public FetchResult fetch() throws Exception {
        CacheMetadata metadata = readMetadata();
        Exception networkFailure;
        try {
            NetworkResponse response = fetchManifest(metadata);
            long now = System.currentTimeMillis();
            if (response.notModified) {
                RemoteNoticePayload payload = readCachedPayload();
                metadata.validatedAtMillis = now;
                if (!TextUtils.isEmpty(response.etag)) metadata.etag = response.etag;
                if (!TextUtils.isEmpty(response.lastModified)) {
                    metadata.lastModified = response.lastModified;
                }
                saveMetadata(metadata);
                return new FetchResult(payload, Source.REVALIDATED_CACHE, now, null);
            }

            RemoteNoticePayload payload = parse(response.body);
            saveManifest(response.body);
            metadata.validatedAtMillis = now;
            metadata.etag = response.etag;
            metadata.lastModified = response.lastModified;
            saveMetadata(metadata);
            return new FetchResult(payload, Source.NETWORK, now, null);
        } catch (Exception error) {
            networkFailure = error;
        }

        try {
            RemoteNoticePayload payload = readCachedPayload();
            long validatedAt = metadata.validatedAtMillis;
            if (validatedAt <= 0L) {
                File readableCache = cacheFile.isFile() ? cacheFile : legacyCacheFile;
                validatedAt = readableCache.lastModified();
            }
            return new FetchResult(payload, Source.STALE_CACHE, validatedAt, networkFailure);
        } catch (Exception cacheFailure) {
            networkFailure.addSuppressed(cacheFailure);
            throw networkFailure;
        }
    }

    private RemoteNoticePayload readCachedPayload() throws Exception {
        File readableCache = cacheFile.isFile() ? cacheFile : legacyCacheFile;
        if (!readableCache.isFile()) throw new IOException("No cached remote configuration");
        try (InputStream input = new FileInputStream(readableCache)) {
            return parse(readLimited(input));
        }
    }

    private NetworkResponse fetchManifest(CacheMetadata metadata) throws IOException {
        if (!isConfigured()) throw new IOException("Remote notice endpoint is not configured");
        try {
            return fetchManifestFromEndpoint(endpoint, metadata);
        } catch (IOException primaryFailure) {
            if (TextUtils.isEmpty(fallbackEndpoint) || endpoint.equals(fallbackEndpoint)) {
                throw primaryFailure;
            }
            try {
                return fetchManifestFromEndpoint(fallbackEndpoint, metadata);
            } catch (IOException fallbackFailure) {
                primaryFailure.addSuppressed(fallbackFailure);
                throw primaryFailure;
            }
        }
    }

    private NetworkResponse fetchManifestFromEndpoint(
            String sourceEndpoint, CacheMetadata metadata) throws IOException {
        URL url = new URL(sourceEndpoint);
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("Remote notice endpoint must use HTTPS");
        }

        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setUseCaches(true);
        connection.setDefaultUseCaches(true);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Cache-Control", "no-cache");
        if (!TextUtils.isEmpty(metadata.etag)) {
            connection.setRequestProperty("If-None-Match", metadata.etag);
        }
        if (!TextUtils.isEmpty(metadata.lastModified)) {
            connection.setRequestProperty("If-Modified-Since", metadata.lastModified);
        }
        try {
            int status = connection.getResponseCode();
            String etag = connection.getHeaderField("ETag");
            String lastModified = connection.getHeaderField("Last-Modified");
            if (status == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return new NetworkResponse(true, "", etag, lastModified);
            }
            if (status < 200 || status >= 300) {
                throw new IOException("Announcement service returned HTTP " + status);
            }
            int contentLength = connection.getContentLength();
            if (contentLength > MAX_RESPONSE_BYTES) {
                throw new IOException("Announcement response is too large");
            }
            try (InputStream input = connection.getInputStream()) {
                return new NetworkResponse(false, readLimited(input), etag, lastModified);
            }
        } finally {
            connection.disconnect();
        }
    }

    private void saveManifest(String manifest) throws IOException {
        writeAtomic(cacheFile, manifest);
    }

    private CacheMetadata readMetadata() {
        CacheMetadata metadata = new CacheMetadata();
        if (!metadataFile.isFile()) return metadata;
        try (InputStream input = new FileInputStream(metadataFile)) {
            JSONObject json = new JSONObject(readLimited(input));
            metadata.validatedAtMillis = json.optLong("validated_at_millis", 0L);
            metadata.etag = json.optString("etag", "");
            metadata.lastModified = json.optString("last_modified", "");
        } catch (Exception ignored) {
            // A corrupt metadata sidecar must never discard an otherwise valid manifest cache.
        }
        return metadata;
    }

    private void saveMetadata(CacheMetadata metadata) throws IOException {
        JSONObject json = new JSONObject();
        try {
            json.put("validated_at_millis", metadata.validatedAtMillis);
            json.put("etag", metadata.etag);
            json.put("last_modified", metadata.lastModified);
        } catch (JSONException impossible) {
            throw new IOException("Unable to serialize remote cache metadata", impossible);
        }
        writeAtomic(metadataFile, json.toString());
    }

    private static void writeAtomic(File destination, String content) throws IOException {
        File temporary = new File(destination.getParentFile(), destination.getName() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temporary, false)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
        if (destination.exists() && !destination.delete()) {
            throw new IOException("Unable to replace remote configuration cache");
        }
        if (!temporary.renameTo(destination)) {
            throw new IOException("Unable to commit remote configuration cache");
        }
    }

    private static String readLimited(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > MAX_RESPONSE_BYTES) {
                throw new IOException("Announcement response is too large");
            }
            output.write(buffer, 0, read);
        }
        return output.toString(StandardCharsets.UTF_8.name());
    }

    static RemoteNoticePayload parse(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        int schema = root.optInt("schema", 1);
        if (schema != 1 && schema != 2) {
            throw new JSONException("Unsupported announcement schema: " + schema);
        }

        List<RemoteNoticePayload.Announcement> announcements = new ArrayList<>();
        List<RemoteNoticePayload.Update> updates = new ArrayList<>();
        boolean hasCollectionPayload = root.optJSONArray("announcements") != null
                || root.optJSONArray("releases") != null
                || root.optJSONArray("update_rules") != null;
        if (schema == 1 && !hasCollectionPayload) {
            JSONObject legacyAnnouncement = root.optJSONObject("announcement");
            if (legacyAnnouncement != null) {
                // Schema 1 announcements used to auto-open, so preserve that behavior.
                announcements.add(parseAnnouncement(legacyAnnouncement, 100));
            }
            JSONObject legacyUpdate = root.optJSONObject("update");
            if (legacyUpdate != null) updates.add(parseLegacyUpdate(legacyUpdate));
        } else {
            JSONArray announcementArray = root.optJSONArray("announcements");
            if (announcementArray != null) {
                for (int index = 0; index < announcementArray.length(); index++) {
                    JSONObject item = announcementArray.optJSONObject(index);
                    if (item != null) announcements.add(parseAnnouncement(item, 0));
                }
            }
            updates.addAll(parseRuleUpdates(root));
        }
        announcements.sort((left, right) -> {
            int priority = Integer.compare(right.getPriority(), left.getPriority());
            if (priority != 0) return priority;
            return right.getPublishedAt().compareTo(left.getPublishedAt());
        });
        updates.sort((left, right) -> {
            int version = Long.compare(
                    right.getLatestVersionCode(), left.getLatestVersionCode());
            if (version != 0) return version;
            return Boolean.compare(right.isForce(), left.isForce());
        });

        RemoteNoticePayload.SecurityMode securityMode = null;
        JSONObject securityJson = root.optJSONObject("security");
        if (securityJson != null) {
            securityMode = new RemoteNoticePayload.SecurityMode(
                    securityJson.optString("id", "").trim(),
                    securityJson.optBoolean("enabled", false),
                    securityJson.optString("title", "").trim(),
                    securityJson.optString("content", "").trim(),
                    securityJson.optString("published_at", "").trim(),
                    securityJson.optString("effective_at", "").trim(),
                    securityJson.optString("expires_at", "").trim(),
                    securityJson.optString("download_url", "").trim(),
                    securityJson.optBoolean("allow_log_export", true),
                    securityJson.optLong("min_version_code", 0L),
                    securityJson.optLong("max_version_code", 0L));
        }
        int parsedSchema = hasCollectionPayload ? 2 : schema;
        return new RemoteNoticePayload(parsedSchema,
                root.optString("revision", "").trim(), announcements, updates, securityMode,
                parseOnboarding(root.optJSONObject("onboarding")));
    }

    private static RemoteNoticePayload.Onboarding parseOnboarding(JSONObject json) {
        if (json == null) return null;
        List<RemoteNoticePayload.Onboarding.Page> pages = new ArrayList<>();
        JSONArray pageArray = json.optJSONArray("pages");
        if (pageArray != null) {
            for (int index = 0; index < pageArray.length(); index++) {
                JSONObject pageJson = pageArray.optJSONObject(index);
                if (pageJson == null) continue;
                String body = pageJson.optString("body", "").trim();
                if (body.isEmpty()) continue;
                pages.add(new RemoteNoticePayload.Onboarding.Page(
                        pageJson.optString("title", "").trim(), body));
            }
        }
        if (pages.isEmpty()) return null;
        return new RemoteNoticePayload.Onboarding(
                json.optString("id", "").trim(),
                json.optBoolean("enabled", false),
                json.optString("display_policy", "first_launch").trim(),
                json.optString("effective_at", "").trim(),
                json.optString("expires_at", "").trim(),
                json.optLong("min_version_code", 0L),
                json.optLong("max_version_code", 0L),
                json.optString("title", "").trim(),
                json.optString("accept_label", "").trim(),
                json.optBoolean("require_math_challenge", true),
                pages);
    }

    private static RemoteNoticePayload.Announcement parseAnnouncement(
            JSONObject announcementJson, int defaultPriority) {
        boolean legacyShowOnce = announcementJson.optBoolean("show_once", true);
        JSONObject highlightJson = announcementJson.optJSONObject("highlight");
        JSONObject actionJson = announcementJson.optJSONObject("action");
        return new RemoteNoticePayload.Announcement(
                announcementJson.optString("id", "").trim(),
                announcementJson.optBoolean("enabled", false),
                announcementJson.optString("title", "").trim(),
                announcementJson.optString("content", "").trim(),
                announcementJson.optString("published_at", "").trim(),
                announcementJson.optString("display_policy",
                        legacyShowOnce ? "once" : "every_start").trim(),
                announcementJson.optString("effective_at", "").trim(),
                announcementJson.optString("expires_at", "").trim(),
                highlightJson == null ? "" : highlightJson.optString("text", "").trim(),
                highlightJson == null ? "primary"
                        : highlightJson.optString("color", "primary").trim(),
                actionJson == null ? "" : actionJson.optString("label", "").trim(),
                actionJson == null ? "" : actionJson.optString("url", "").trim(),
                actionJson != null && actionJson.optBoolean("confirm", true),
                Math.max(0, announcementJson.optInt("priority", defaultPriority)));
    }

    private static RemoteNoticePayload.Update parseLegacyUpdate(JSONObject updateJson) {
        boolean legacyForce = updateJson.optBoolean("force", false);
        return new RemoteNoticePayload.Update(
                updateJson.optBoolean("enabled", true),
                updateJson.optBoolean("paused", false),
                updateJson.optLong("latest_version_code", 0L),
                updateJson.optLong("min_supported_version_code", 0L),
                updateJson.optLong("applies_to_min_version_code", 0L),
                updateJson.optLong("applies_to_max_version_code", 0L),
                updateJson.optString("latest_version_name", "").trim(),
                updateJson.optString("title", "").trim(),
                updateJson.optString("content", "").trim(),
                updateJson.optString("url", "").trim(),
                updateJson.optString("mode", legacyForce ? "force" : "optional").trim(),
                legacyForce,
                updateJson.optString("effective_at", "").trim(),
                updateJson.optString("expires_at", "").trim(),
                updateJson.optString("release_id", "").trim(),
                updateJson.optString("published_at", "").trim(),
                updateJson.optLong("apk_size_bytes", 0L),
                updateJson.optString("sha256", "").trim(),
                updateJson.optString("download_channel", "UC网盘").trim());
    }

    private static List<RemoteNoticePayload.Update> parseRuleUpdates(JSONObject root)
            throws JSONException {
        Map<String, JSONObject> releases = new HashMap<>();
        JSONArray releaseArray = root.optJSONArray("releases");
        if (releaseArray != null) {
            for (int index = 0; index < releaseArray.length(); index++) {
                JSONObject release = releaseArray.optJSONObject(index);
                if (release == null) continue;
                String id = release.optString("id", "").trim();
                if (id.isEmpty()) throw new JSONException("Release id is required");
                if (releases.put(id, release) != null) {
                    throw new JSONException("Duplicate release id: " + id);
                }
            }
        }

        List<RemoteNoticePayload.Update> updates = new ArrayList<>();
        JSONArray ruleArray = root.optJSONArray("update_rules");
        if (ruleArray == null) return updates;
        for (int index = 0; index < ruleArray.length(); index++) {
            JSONObject rule = ruleArray.optJSONObject(index);
            if (rule == null) continue;
            String releaseId = rule.optString("release_id", "").trim();
            JSONObject release = releases.get(releaseId);
            if (release == null) {
                throw new JSONException("Update rule references missing release: " + releaseId);
            }
            boolean force = rule.optBoolean("force", false);
            updates.add(new RemoteNoticePayload.Update(
                    rule.optBoolean("enabled", true),
                    rule.optBoolean("paused", false),
                    release.optLong("version_code", 0L),
                    rule.optLong("min_supported_version_code", 0L),
                    rule.optLong("applies_to_min_version_code", 0L),
                    rule.optLong("applies_to_max_version_code", 0L),
                    release.optString("version_name", "").trim(),
                    release.optString("title", "").trim(),
                    release.optString("content", "").trim(),
                    release.optString("url", "").trim(),
                    rule.optString("mode", force ? "force" : "optional").trim(),
                    force,
                    rule.optString("effective_at", "").trim(),
                    rule.optString("expires_at", "").trim(),
                    releaseId,
                    release.optString("published_at", "").trim(),
                    release.optLong("apk_size_bytes", 0L),
                    release.optString("sha256", "").trim(),
                    release.optString("download_channel", "UC网盘").trim()));
        }
        return updates;
    }
}

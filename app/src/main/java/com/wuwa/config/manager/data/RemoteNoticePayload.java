package com.wuwa.config.manager.data;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Parsed, immutable remote announcement and update configuration. */
public final class RemoteNoticePayload {
    private final int schema;
    private final String revision;
    private final List<Announcement> announcements;
    private final List<Update> updates;
    @Nullable private final SecurityMode securityMode;
    @Nullable private final Onboarding onboarding;

    public RemoteNoticePayload(
            int schema,
            String revision,
            List<Announcement> announcements,
            List<Update> updates,
            @Nullable SecurityMode securityMode) {
        this(schema, revision, announcements, updates, securityMode, null);
    }

    public RemoteNoticePayload(
            int schema,
            String revision,
            List<Announcement> announcements,
            List<Update> updates,
            @Nullable SecurityMode securityMode,
            @Nullable Onboarding onboarding) {
        this.schema = schema;
        this.revision = revision;
        this.announcements = Collections.unmodifiableList(new ArrayList<>(announcements));
        this.updates = Collections.unmodifiableList(new ArrayList<>(updates));
        this.securityMode = securityMode;
        this.onboarding = onboarding;
    }

    public int getSchema() {
        return schema;
    }

    public String getRevision() {
        return revision;
    }

    @Nullable
    public Announcement getAnnouncement() {
        return announcements.isEmpty() ? null : announcements.get(0);
    }

    public List<Announcement> getAnnouncements() {
        return announcements;
    }

    @Nullable
    public Update getUpdate() {
        return updates.isEmpty() ? null : updates.get(0);
    }

    public List<Update> getUpdates() {
        return updates;
    }

    @Nullable
    public SecurityMode getSecurityMode() {
        return securityMode;
    }

    @Nullable
    public Onboarding getOnboarding() {
        return onboarding;
    }

    /** Server-delivered onboarding pages, shown in the first-run dialog or as a startup notice. */
    public static final class Onboarding {
        private final String id;
        private final boolean enabled;
        private final String displayPolicy;
        private final String effectiveAt;
        private final String expiresAt;
        private final long minVersionCode;
        private final long maxVersionCode;
        private final String title;
        private final String acceptLabel;
        private final boolean requireMathChallenge;
        private final List<Page> pages;

        public Onboarding(
                String id,
                boolean enabled,
                String displayPolicy,
                String effectiveAt,
                String expiresAt,
                long minVersionCode,
                long maxVersionCode,
                String title,
                String acceptLabel,
                boolean requireMathChallenge,
                List<Page> pages) {
            this.id = id;
            this.enabled = enabled;
            this.displayPolicy = displayPolicy;
            this.effectiveAt = effectiveAt;
            this.expiresAt = expiresAt;
            this.minVersionCode = minVersionCode;
            this.maxVersionCode = maxVersionCode;
            this.title = title;
            this.acceptLabel = acceptLabel;
            this.requireMathChallenge = requireMathChallenge;
            this.pages = Collections.unmodifiableList(new ArrayList<>(pages));
        }

        public String getId() { return id; }
        public boolean isEnabled() { return enabled; }
        public String getDisplayPolicy() { return displayPolicy; }
        public String getEffectiveAt() { return effectiveAt; }
        public String getExpiresAt() { return expiresAt; }
        public long getMinVersionCode() { return minVersionCode; }
        public long getMaxVersionCode() { return maxVersionCode; }
        public String getTitle() { return title; }
        public String getAcceptLabel() { return acceptLabel; }
        public boolean isRequireMathChallenge() { return requireMathChallenge; }
        public List<Page> getPages() { return pages; }

        public static final class Page {
            private final String title;
            private final String body;

            public Page(String title, String body) {
                this.title = title;
                this.body = body;
            }

            public String getTitle() { return title; }
            public String getBody() { return body; }
        }
    }

    public static final class SecurityMode {
        private final String id;
        private final boolean enabled;
        private final String title;
        private final String content;
        private final String publishedAt;
        private final String effectiveAt;
        private final String expiresAt;
        private final String downloadUrl;
        private final boolean allowLogExport;
        private final long minimumVersionCode;
        private final long maximumVersionCode;

        public SecurityMode(String id, boolean enabled, String title, String content,
                String publishedAt, String effectiveAt,
                String expiresAt, String downloadUrl, boolean allowLogExport,
                long minimumVersionCode,
                long maximumVersionCode) {
            this.id = id;
            this.enabled = enabled;
            this.title = title;
            this.content = content;
            this.publishedAt = publishedAt;
            this.effectiveAt = effectiveAt;
            this.expiresAt = expiresAt;
            this.downloadUrl = downloadUrl;
            this.allowLogExport = allowLogExport;
            this.minimumVersionCode = minimumVersionCode;
            this.maximumVersionCode = maximumVersionCode;
        }

        public String getId() { return id; }
        public boolean isEnabled() { return enabled; }
        public String getTitle() { return title; }
        public String getContent() { return content; }
        public String getPublishedAt() { return publishedAt; }
        public String getEffectiveAt() { return effectiveAt; }
        public String getExpiresAt() { return expiresAt; }
        public String getDownloadUrl() { return downloadUrl; }
        public boolean isLogExportAllowed() { return allowLogExport; }
        public long getMinimumVersionCode() { return minimumVersionCode; }
        public long getMaximumVersionCode() { return maximumVersionCode; }
    }

    public static final class Announcement {
        private final String id;
        private final boolean enabled;
        private final String title;
        private final String content;
        private final String publishedAt;
        private final String displayPolicy;
        private final String effectiveAt;
        private final String expiresAt;
        private final String highlightText;
        private final String highlightColor;
        private final String actionLabel;
        private final String actionUrl;
        private final boolean actionConfirm;
        private final int priority;

        public Announcement(
                String id,
                boolean enabled,
                String title,
                String content,
                String publishedAt,
                String displayPolicy,
                String effectiveAt,
                String expiresAt,
                String highlightText,
                String highlightColor,
                String actionLabel,
                String actionUrl,
                boolean actionConfirm,
                int priority) {
            this.id = id;
            this.enabled = enabled;
            this.title = title;
            this.content = content;
            this.publishedAt = publishedAt;
            this.displayPolicy = displayPolicy;
            this.effectiveAt = effectiveAt;
            this.expiresAt = expiresAt;
            this.highlightText = highlightText;
            this.highlightColor = highlightColor;
            this.actionLabel = actionLabel;
            this.actionUrl = actionUrl;
            this.actionConfirm = actionConfirm;
            this.priority = priority;
        }

        public String getId() {
            return id;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public String getTitle() {
            return title;
        }

        public String getContent() {
            return content;
        }

        public String getPublishedAt() {
            return publishedAt;
        }

        public String getDisplayPolicy() {
            return displayPolicy;
        }

        public String getEffectiveAt() {
            return effectiveAt;
        }

        public String getExpiresAt() {
            return expiresAt;
        }

        public String getHighlightText() {
            return highlightText;
        }

        public String getHighlightColor() {
            return highlightColor;
        }

        public String getActionLabel() {
            return actionLabel;
        }

        public String getActionUrl() {
            return actionUrl;
        }

        public boolean isActionConfirm() {
            return actionConfirm;
        }

        public int getPriority() {
            return priority;
        }
    }

    public static final class Update {
        private final boolean enabled;
        private final boolean paused;
        private final long latestVersionCode;
        private final long minimumSupportedVersionCode;
        private final long appliesToMinimumVersionCode;
        private final long appliesToMaximumVersionCode;
        private final String latestVersionName;
        private final String title;
        private final String content;
        private final String url;
        private final String mode;
        private final boolean force;
        private final String effectiveAt;
        private final String expiresAt;
        private final String releaseId;
        private final String publishedAt;
        private final long apkSizeBytes;
        private final String sha256;
        private final String downloadChannel;

        public Update(
                boolean enabled,
                boolean paused,
                long latestVersionCode,
                long minimumSupportedVersionCode,
                long appliesToMinimumVersionCode,
                long appliesToMaximumVersionCode,
                String latestVersionName,
                String title,
                String content,
                String url,
                String mode,
                boolean force,
                String effectiveAt,
                String expiresAt,
                String releaseId,
                String publishedAt,
                long apkSizeBytes,
                String sha256,
                String downloadChannel) {
            this.enabled = enabled;
            this.paused = paused;
            this.latestVersionCode = latestVersionCode;
            this.minimumSupportedVersionCode = minimumSupportedVersionCode;
            this.appliesToMinimumVersionCode = appliesToMinimumVersionCode;
            this.appliesToMaximumVersionCode = appliesToMaximumVersionCode;
            this.latestVersionName = latestVersionName;
            this.title = title;
            this.content = content;
            this.url = url;
            this.mode = mode;
            this.force = force;
            this.effectiveAt = effectiveAt;
            this.expiresAt = expiresAt;
            this.releaseId = releaseId;
            this.publishedAt = publishedAt;
            this.apkSizeBytes = apkSizeBytes;
            this.sha256 = sha256;
            this.downloadChannel = downloadChannel;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public boolean isPaused() {
            return paused;
        }

        public long getLatestVersionCode() {
            return latestVersionCode;
        }

        public long getMinimumSupportedVersionCode() {
            return minimumSupportedVersionCode;
        }

        public long getAppliesToMinimumVersionCode() {
            return appliesToMinimumVersionCode;
        }

        public long getAppliesToMaximumVersionCode() {
            return appliesToMaximumVersionCode;
        }

        public String getLatestVersionName() {
            return latestVersionName;
        }

        public String getTitle() {
            return title;
        }

        public String getContent() {
            return content;
        }

        public String getUrl() {
            return url;
        }

        public String getMode() {
            return mode;
        }

        public boolean isForce() {
            return force || "force".equalsIgnoreCase(mode);
        }

        public String getEffectiveAt() {
            return effectiveAt;
        }

        public String getExpiresAt() {
            return expiresAt;
        }

        public String getReleaseId() {
            return releaseId;
        }

        public String getPublishedAt() {
            return publishedAt;
        }

        public long getApkSizeBytes() {
            return apkSizeBytes;
        }

        public String getSha256() {
            return sha256;
        }

        public String getDownloadChannel() {
            return downloadChannel;
        }
    }
}

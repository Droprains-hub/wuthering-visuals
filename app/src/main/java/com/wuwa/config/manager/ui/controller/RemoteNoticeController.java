package com.wuwa.config.manager.ui.controller;

import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.wuwa.config.manager.BuildConfig;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.data.DailyActiveReporter;
import com.wuwa.config.manager.data.RemoteNoticeEvaluator;
import com.wuwa.config.manager.data.RemoteNoticePayload;
import com.wuwa.config.manager.data.RemoteNoticeRepository;
import com.wuwa.config.manager.diagnostics.AppLogger;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/** Owns remote announcement, security-mode and update polling policy. */
public final class RemoteNoticeController {
    private static final String TAG = "WuwaRemoteNotice";
    private static final String KEY_LAST_ANNOUNCEMENT_ID = "last_announcement_id";
    private static final String KEY_LAST_DAILY_ANNOUNCEMENT_ID =
            "last_daily_announcement_id";
    private static final String KEY_LAST_DAILY_ANNOUNCEMENT_DATE =
            "last_daily_announcement_date";
    private static final String KEY_IGNORED_UPDATE_VERSION_CODE =
            "ignored_update_version_code";
    private static final int MAX_RETRIES = 1;
    private static final long RETRY_DELAY_MS = 3_000L;
    private static final long LOCK_CACHE_MAX_AGE_MS = 6L * 60L * 60L * 1_000L;

    public interface Host {
        String string(int resourceId);
        String string(int resourceId, Object... arguments);
        String displayRemoteVersion(RemoteNoticePayload.Update update);
        void setAnnouncementStatus(CharSequence status);
        void setUpdateStatus(CharSequence status);
        void showServiceUnconfigured();
        void showRequestFailure(String detail);
        void showAnnouncementCenterEmpty();
        void showUnconfirmedUpdateStatus();
        void showNoUpdateMessage();
        void dismissMandatoryUpdate();
        void showAnnouncement(RemoteNoticePayload.Announcement announcement);
        void showAnnouncements(List<RemoteNoticePayload.Announcement> announcements);
        void showUpdate(RemoteNoticePayload.Update update);
    }

    private final SharedPreferences preferences;
    private final RemoteNoticeRepository repository;
    private final DailyActiveReporter activeReporter;
    private final ExecutorService worker;
    private final Handler mainHandler;
    private final Host host;
    private final Set<String> announcementsShownThisSession = new HashSet<>();

    private boolean requestRunning;
    private boolean automaticCheckPerformed;
    private boolean destroyed;
    private RemoteNoticePayload lastPayload;

    public RemoteNoticeController(
            SharedPreferences preferences,
            RemoteNoticeRepository repository,
            DailyActiveReporter activeReporter,
            ExecutorService worker,
            Handler mainHandler,
            Host host) {
        this.preferences = preferences;
        this.repository = repository;
        this.activeReporter = activeReporter;
        this.worker = worker;
        this.mainHandler = mainHandler;
        this.host = host;
    }

    /** 最近一次拉取到的公告列表（设置页直接展示第一条）。 */
    public List<RemoteNoticePayload.Announcement> currentAnnouncements() {
        if (lastPayload == null) return new ArrayList<>();
        return usableAnnouncements(lastPayload);
    }

    public void openAnnouncementCenter() {
        if (!isConfigured()) {
            host.showServiceUnconfigured();
            return;
        }
        List<RemoteNoticePayload.Announcement> announcements = lastPayload == null
                ? new ArrayList<>() : usableAnnouncements(lastPayload);
        if (!announcements.isEmpty()) {
            host.showAnnouncements(announcements);
        } else {
            requestManifest(true, true);
        }
    }

    public void checkUpdates(boolean userInitiated) {
        if (!isConfigured()) {
            updateUnconfiguredStatus();
            if (userInitiated) host.showServiceUnconfigured();
            return;
        }
        if (!userInitiated && automaticCheckPerformed) return;
        requestManifest(userInitiated, false);
    }

    public boolean isConfigured() {
        return repository != null && repository.isConfigured();
    }

    public void updateUnconfiguredStatus() {
        if (isConfigured()) return;
        host.setAnnouncementStatus(host.string(R.string.announcement_service_unconfigured));
        host.setUpdateStatus(host.string(
                R.string.current_version_click_check, BuildConfig.VERSION_NAME));
    }

    public void markAnnouncementShown(RemoteNoticePayload.Announcement announcement) {
        if (announcement == null || TextUtils.isEmpty(announcement.getId())) return;
        announcementsShownThisSession.add(announcement.getId());
        String policy = announcement.getDisplayPolicy();
        if ("every_start".equalsIgnoreCase(policy)) return;
        SharedPreferences.Editor editor = preferences.edit();
        if ("daily".equalsIgnoreCase(policy)) {
            editor.putString(KEY_LAST_DAILY_ANNOUNCEMENT_ID, announcement.getId());
            editor.putString(
                    KEY_LAST_DAILY_ANNOUNCEMENT_DATE,
                    new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()));
        } else {
            editor.putString(KEY_LAST_ANNOUNCEMENT_ID, announcement.getId());
        }
        editor.apply();
    }

    public void ignoreUpdate(long versionCode) {
        preferences.edit().putLong(KEY_IGNORED_UPDATE_VERSION_CODE, versionCode).apply();
    }

    public boolean isMandatoryUpdate(RemoteNoticePayload.Update update) {
        return update != null && (update.isForce()
                || BuildConfig.VERSION_CODE < update.getMinimumSupportedVersionCode());
    }

    public void destroy() {
        destroyed = true;
    }

    private void requestManifest(boolean userInitiated, boolean announcementOnly) {
        if (requestRunning || !isConfigured()) return;
        AppLogger.info("RemoteNotice", "Manifest request started; userInitiated="
                + userInitiated + ", announcementOnly=" + announcementOnly);
        if (!userInitiated && !announcementOnly) automaticCheckPerformed = true;
        requestRunning = true;
        if (announcementOnly) {
            host.setAnnouncementStatus(host.string(R.string.announcement_loading));
        } else {
            host.setUpdateStatus(host.string(R.string.checking_updates));
        }
        performRequest(userInitiated, announcementOnly, 0);
    }

    private void performRequest(boolean userInitiated, boolean announcementOnly, int attempt) {
        if (destroyed) return;
        try {
            worker.execute(() -> {
                try {
                    RemoteNoticeRepository.FetchResult fetchResult = repository.fetch();
                    mainHandler.post(() -> {
                        if (destroyed) return;
                        if (fetchResult.getSource() == RemoteNoticeRepository.Source.STALE_CACHE
                                && attempt < MAX_RETRIES) {
                            host.setUpdateStatus(host.string(R.string.update_check_retrying));
                            AppLogger.warn("RemoteNotice", "Network unavailable; retrying manifest");
                            mainHandler.postDelayed(
                                    () -> performRequest(
                                            userInitiated, announcementOnly, attempt + 1),
                                    RETRY_DELAY_MS);
                            return;
                        }
                        requestRunning = false;
                        RemoteNoticePayload payload = fetchResult.getPayload();
                        lastPayload = payload;
                        List<RemoteNoticePayload.Announcement> announcements =
                                usableAnnouncements(payload);
                    RemoteNoticePayload.Update update = selectUsableUpdate(payload);
                    Log.i(TAG, "Manifest loaded: announcements=" + announcements.size()
                            + ", latestCode="
                            + (update == null ? 0L : update.getLatestVersionCode()));
                    AppLogger.info("RemoteNotice", "Manifest loaded; announcements="
                            + announcements.size()
                            + ", latestCode="
                            + (update == null ? 0L : update.getLatestVersionCode()));
                    applyManifest(fetchResult, userInitiated, announcementOnly);
                });
                if (fetchResult.isNetworkConfirmed() && activeReporter != null) {
                    activeReporter.reportIfNeeded();
                }
            } catch (Exception error) {
                Log.w(TAG, "Manifest request failed", error);
                AppLogger.error("RemoteNotice", "Manifest request failed", error);
                mainHandler.post(() -> handleFailure(
                        userInitiated, announcementOnly, attempt, error));
            }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // The activity was recreated (主题/强调色切换) and shut the worker down mid-flight.
        }
    }

    private void handleFailure(
            boolean userInitiated,
            boolean announcementOnly,
            int attempt,
            Exception error) {
        if (destroyed) return;
        if (attempt < MAX_RETRIES) {
            host.setUpdateStatus(host.string(R.string.update_check_retrying));
            mainHandler.postDelayed(
                    () -> performRequest(userInitiated, announcementOnly, attempt + 1),
                    RETRY_DELAY_MS);
            return;
        }
        requestRunning = false;
        host.setAnnouncementStatus(host.string(R.string.announcement_check_failed));
        host.setUpdateStatus(host.string(R.string.update_check_failed));
        if (userInitiated) host.showRequestFailure(safeMessage(error));
    }

    private void applyManifest(
            RemoteNoticeRepository.FetchResult fetchResult,
            boolean userInitiated,
            boolean announcementOnly) {
        RemoteNoticePayload payload = fetchResult.getPayload();
        long now = System.currentTimeMillis();
        boolean trustedForLocking = fetchResult.isNetworkConfirmed()
                || RemoteNoticeEvaluator.isCacheFreshEnough(
                        fetchResult.getValidatedAtMillis(), now, LOCK_CACHE_MAX_AGE_MS);

        List<RemoteNoticePayload.Announcement> announcements = usableAnnouncements(payload);
        RemoteNoticePayload.Announcement announcement = announcements.isEmpty()
                ? null : announcements.get(0);
        RemoteNoticePayload.Update update = selectUsableUpdate(payload);
        host.setAnnouncementStatus(
                isUsableAnnouncement(announcement)
                        ? announcement.getTitle()
                        : host.string(R.string.announcement_empty));

        boolean updateAvailable = trustedForLocking && isUsableUpdate(update);
        if (!updateAvailable) host.dismissMandatoryUpdate();
        if (updateAvailable) {
            host.setUpdateStatus(host.string(
                    R.string.update_available_format, host.displayRemoteVersion(update)));
        } else if (!fetchResult.isNetworkConfirmed()) {
            host.setUpdateStatus(host.string(R.string.update_cache_status));
        } else {
            host.setUpdateStatus(host.string(
                    R.string.latest_version_ready, BuildConfig.VERSION_NAME));
        }

        if (announcementOnly) {
            if (!announcements.isEmpty()) {
                host.showAnnouncements(announcements);
            } else {
                host.showAnnouncementCenterEmpty();
            }
            return;
        }

        if (updateAvailable) {
            long ignoredVersion = preferences.getLong(KEY_IGNORED_UPDATE_VERSION_CODE, 0L);
            if (userInitiated || isMandatoryUpdate(update)
                    || update.getLatestVersionCode() != ignoredVersion) {
                host.showUpdate(update);
            }
            return;
        }
        RemoteNoticePayload.Announcement automaticAnnouncement =
                selectAutomaticAnnouncement(announcements);
        if (!userInitiated && automaticAnnouncement != null) {
            host.showAnnouncement(automaticAnnouncement);
            return;
        }
        if (userInitiated) {
            if (!fetchResult.isNetworkConfirmed()) {
                host.showUnconfirmedUpdateStatus();
            } else {
                host.showNoUpdateMessage();
            }
        }
    }

    private boolean isUsableAnnouncement(RemoteNoticePayload.Announcement announcement) {
        return announcement != null
                && announcement.isEnabled()
                && !TextUtils.isEmpty(announcement.getTitle())
                && !TextUtils.isEmpty(announcement.getContent())
                && RemoteNoticeEvaluator.isActiveWindow(
                        announcement.getEffectiveAt(),
                        announcement.getExpiresAt(),
                        System.currentTimeMillis());
    }

    private List<RemoteNoticePayload.Announcement> usableAnnouncements(
            RemoteNoticePayload payload) {
        List<RemoteNoticePayload.Announcement> usable = new ArrayList<>();
        for (RemoteNoticePayload.Announcement announcement : payload.getAnnouncements()) {
            if (isUsableAnnouncement(announcement)) usable.add(announcement);
        }
        return usable;
    }

    @Nullable
    private RemoteNoticePayload.Announcement selectAutomaticAnnouncement(
            List<RemoteNoticePayload.Announcement> announcements) {
        for (RemoteNoticePayload.Announcement announcement : announcements) {
            if (announcement.getPriority() > 0 && shouldAutomaticallyShow(announcement)) {
                return announcement;
            }
        }
        return null;
    }

    @Nullable
    private RemoteNoticePayload.Update selectUsableUpdate(RemoteNoticePayload payload) {
        for (RemoteNoticePayload.Update update : payload.getUpdates()) {
            if (isUsableUpdate(update)) return update;
        }
        return null;
    }

    private boolean isUsableUpdate(RemoteNoticePayload.Update update) {
        if (update == null
                || !update.isEnabled()
                || update.isPaused()
                || !RemoteNoticeEvaluator.hasExplicitUpdateAudience(
                        update.getAppliesToMinimumVersionCode(),
                        update.getAppliesToMaximumVersionCode())
                || !RemoteNoticeEvaluator.isUpdateApplicable(
                        BuildConfig.VERSION_CODE,
                        update.getLatestVersionCode(),
                        update.getAppliesToMinimumVersionCode(),
                        update.getAppliesToMaximumVersionCode())
                || !RemoteNoticeEvaluator.isActiveWindow(
                        update.getEffectiveAt(),
                        update.getExpiresAt(),
                        System.currentTimeMillis())) {
            return false;
        }
        Uri uri = Uri.parse(update.getUrl());
        boolean safeUrl = "https".equalsIgnoreCase(uri.getScheme())
                && !TextUtils.isEmpty(uri.getHost());
        if (!safeUrl) AppLogger.warn("RemoteNotice", "Ignored update with invalid HTTPS URL");
        return safeUrl;
    }

    private boolean shouldAutomaticallyShow(RemoteNoticePayload.Announcement announcement) {
        if (!isUsableAnnouncement(announcement)
                || TextUtils.isEmpty(announcement.getId())) return false;
        String policy = announcement.getDisplayPolicy();
        if ("every_start".equalsIgnoreCase(policy)) {
            return !announcementsShownThisSession.contains(announcement.getId());
        }
        if ("daily".equalsIgnoreCase(policy)) {
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
            return !announcement.getId().equals(
                    preferences.getString(KEY_LAST_DAILY_ANNOUNCEMENT_ID, ""))
                    || !today.equals(preferences.getString(
                            KEY_LAST_DAILY_ANNOUNCEMENT_DATE, ""));
        }
        return !announcement.getId().equals(
                preferences.getString(KEY_LAST_ANNOUNCEMENT_ID, ""));
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }
}

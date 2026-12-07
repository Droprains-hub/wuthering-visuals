package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;

import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.data.RemoteNoticePayload;

import java.util.Locale;

/**
 * 公告 / 更新的展示格式：文件大小、哈希缩写、版本号、下载渠道、正文高亮。
 *
 * <p>都是纯展示逻辑，从 MainActivity 抽出来，公告文案或配色调整只改这一个文件。</p>
 */
public final class RemoteNoticeFormatter {

    private RemoteNoticeFormatter() {}

    public static String fileSize(long bytes) {
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024f);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024f * 1024f));
    }

    public static String abbreviateHash(String hash) {
        String normalized = hash == null ? "" : hash.trim().toUpperCase(Locale.ROOT);
        if (normalized.length() <= 20) return normalized;
        return normalized.substring(0, 12) + "…" + normalized.substring(normalized.length() - 8);
    }

    public static String version(RemoteNoticePayload.Update update) {
        return TextUtils.isEmpty(update.getLatestVersionName())
                ? String.valueOf(update.getLatestVersionCode())
                : update.getLatestVersionName();
    }

    /**
     * 下载渠道是展示信息，不可直接信任：旧清单曾被非 UTF-8 代码页写坏，
     * 把「UC网盘」变成乱码。识别 UC 链接 / 前缀后改用本地文案。
     */
    public static String downloadChannel(Activity activity, RemoteNoticePayload.Update update) {
        String channel = update.getDownloadChannel() == null
                ? "" : update.getDownloadChannel().trim();
        String url = update.getUrl() == null ? "" : update.getUrl().trim();
        if ((channel.length() >= 2 && channel.regionMatches(true, 0, "UC", 0, 2))
                || url.toLowerCase(Locale.ROOT).contains("drive.uc.cn")) {
            return activity.getString(R.string.update_download_channel_uc);
        }
        return channel;
    }

    /** 公告正文里把 highlightText 染成指定颜色（红/橙/绿/默认主色）。 */
    public static CharSequence styledBody(Activity activity,
            RemoteNoticePayload.Announcement announcement) {
        String content = announcement.getContent();
        String highlight = announcement.getHighlightText();
        if (TextUtils.isEmpty(highlight) || content == null || !content.contains(highlight)) {
            return content;
        }
        int color;
        switch (announcement.getHighlightColor() == null
                ? "" : announcement.getHighlightColor().toLowerCase(Locale.ROOT)) {
            case "red":
                color = MaterialColors.getColor(activity,
                        android.R.attr.colorError, activity.getColor(R.color.wuwa_error));
                break;
            case "orange":
                color = ContextCompat.getColor(activity, R.color.wuwa_warning);
                break;
            case "green":
                color = ContextCompat.getColor(activity, R.color.wuwa_success);
                break;
            default:
                color = MaterialColors.getColor(activity,
                        android.R.attr.colorAccent, activity.getColor(R.color.wuwa_primary));
                break;
        }
        SpannableString styled = new SpannableString(content);
        int start = 0;
        while ((start = content.indexOf(highlight, start)) >= 0) {
            int end = start + highlight.length();
            styled.setSpan(new ForegroundColorSpan(color), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            start = end;
        }
        return styled;
    }
}

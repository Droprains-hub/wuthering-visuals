package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.data.RemoteNoticePayload;

import java.util.List;

/**
 * 公告中心 / 公告详情 / 通用公告弹窗。
 *
 * <p>从 MainActivity 抽出：原来的三个方法各自处理布局、按钮与文案，
 * 现在统一走 {@link DialogFactory} 的入场动画与滚动上限。</p>
 */
public final class RemoteNoticeDialogs {

    public interface Host {
        String formatTimestamp(String raw);

        boolean isSafeUrl(String rawUrl);

        CharSequence styledBody(RemoteNoticePayload.Announcement announcement);

        void onAnnouncementShown(RemoteNoticePayload.Announcement announcement);

        void openAnnouncementAction(RemoteNoticePayload.Announcement announcement);
    }

    private final Activity activity;
    private final DialogFactory dialogs;
    private final Host host;

    public RemoteNoticeDialogs(Activity activity, DialogFactory dialogs, Host host) {
        this.activity = activity;
        this.dialogs = dialogs;
        this.host = host;
    }

    /** 通用公告弹窗：标题 / 元信息 / 徽标 / 正文 / 主次按钮。 */
    public AlertDialog build(
            int iconResource,
            CharSequence title,
            CharSequence metadata,
            CharSequence badge,
            CharSequence body,
            boolean mandatory,
            CharSequence positiveText,
            Runnable positiveAction,
            int negativeText,
            Runnable negativeAction) {
        View content = activity.getLayoutInflater()
                .inflate(R.layout.dialog_remote_notice, null, false);
        ((ImageView) content.findViewById(R.id.remote_notice_icon))
                .setImageResource(iconResource);
        ((TextView) content.findViewById(R.id.remote_notice_title)).setText(title);
        ((TextView) content.findViewById(R.id.remote_notice_meta)).setText(metadata);
        TextView badgeView = content.findViewById(R.id.remote_notice_badge);
        if (TextUtils.isEmpty(badge)) {
            badgeView.setVisibility(View.GONE);
        } else {
            badgeView.setText(badge);
            badgeView.setVisibility(View.VISIBLE);
        }
        ((TextView) content.findViewById(R.id.remote_notice_content)).setText(body);
        MaterialButton positive = content.findViewById(R.id.remote_notice_positive);
        MaterialButton negative = content.findViewById(R.id.remote_notice_negative);
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .setCancelable(!mandatory)
                .create();
        dialog.setCanceledOnTouchOutside(!mandatory);
        positive.setText(positiveText);
        positive.setOnClickListener(view -> {
            if (positiveAction != null) positiveAction.run();
            if (!mandatory || positiveAction == null) dialog.dismiss();
        });
        if (negativeText == 0) {
            negative.setVisibility(View.GONE);
        } else {
            negative.setText(negativeText);
            negative.setOnClickListener(view -> {
                if (negativeAction != null) negativeAction.run();
                dialog.dismiss();
            });
        }
        dialog.show();
        dialogs.capScrollArea(content.findViewById(R.id.remote_notice_scroll), 0.38f, 320);
        Window window = dialog.getWindow();
        if (window != null) {
            int width = activity.getResources().getDisplayMetrics().widthPixels;
            int height = activity.getResources().getDisplayMetrics().heightPixels;
            if (width > height) {
                int maxWidth = (int) (720 * activity.getResources().getDisplayMetrics().density);
                window.setLayout(Math.min((int) (width * 0.86f), maxWidth),
                        ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        }
        dialogs.animateEntrance(dialog);
        return dialog;
    }

    public void showAnnouncementCenter(List<RemoteNoticePayload.Announcement> announcements) {
        CharSequence[] labels = new CharSequence[announcements.size()];
        CharSequence[] details = new CharSequence[announcements.size()];
        int[] icons = new int[announcements.size()];
        for (int index = 0; index < announcements.size(); index++) {
            RemoteNoticePayload.Announcement announcement = announcements.get(index);
            labels[index] = announcement.getTitle();
            String published = TextUtils.isEmpty(announcement.getPublishedAt())
                    ? "" : host.formatTimestamp(announcement.getPublishedAt());
            if (announcement.getPriority() > 0) {
                details[index] = TextUtils.isEmpty(published)
                        ? activity.getString(R.string.announcement_pinned)
                        : activity.getString(R.string.announcement_pinned_with_time, published);
            } else {
                details[index] = published;
            }
            icons[index] = R.drawable.ic_campaign;
        }
        dialogs.showChoice(
                activity.getString(R.string.announcement_center),
                activity.getString(R.string.announcement_center_description),
                labels, details, icons,
                index -> showAnnouncement(announcements.get(index)));
    }

    public void showAnnouncement(RemoteNoticePayload.Announcement announcement) {
        String metadata = TextUtils.isEmpty(announcement.getPublishedAt())
                ? activity.getString(R.string.remote_announcement_label)
                : activity.getString(R.string.published_format,
                        host.formatTimestamp(announcement.getPublishedAt()));
        boolean hasAction = !TextUtils.isEmpty(announcement.getActionLabel())
                && host.isSafeUrl(announcement.getActionUrl());
        AlertDialog dialog = build(
                R.drawable.ic_campaign,
                announcement.getTitle(),
                metadata,
                activity.getString(R.string.announcement_type_normal),
                host.styledBody(announcement),
                false,
                hasAction ? announcement.getActionLabel()
                        : activity.getString(R.string.announcement_got_it),
                hasAction ? () -> host.openAnnouncementAction(announcement) : null,
                hasAction ? R.string.close : 0,
                null);
        dialog.setOnDismissListener(ignored -> host.onAnnouncementShown(announcement));
    }
}

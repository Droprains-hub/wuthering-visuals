package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.view.View;
import android.view.ViewGroup;
import android.animation.TimeInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.ui.InteractiveMotion;
import com.wuwa.config.manager.ui.UiAccessibility;

/**
 * 统一弹窗工厂：信息面板（成功/警告/错误/提示）与列表选择面板，
 * 含入场/退场动画、滚动高度上限、列表逐项入场。
 *
 * <p>从 MainActivity 抽出 146 行；Activity 只保留同名方法做委托，调用方无需改动。</p>
 */
public final class DialogFactory {

    public enum Tone { INFO, SUCCESS, WARNING, ERROR }

    public interface ChoiceAction {
        void onChoice(int index);
    }

    /** Activity 提供的能力：主题色解析、动画开关、窗口适配。 */
    public interface Host {
        int dp(int value);

        boolean animationsEnabled();

        boolean destroyed();

        TimeInterpolator exit();

        TimeInterpolator emphasized();

        void applyAdaptiveDialogWindow(Dialog dialog);

        int resolveStatusColor(View view, int colorResource);
    }

    private final Activity activity;
    private final Host host;

    public DialogFactory(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public AlertDialog showPanel(
            CharSequence title,
            CharSequence message,
            Tone tone,
            int negativeText,
            Runnable negativeAction,
            int positiveText,
            Runnable positiveAction,
            boolean destructive) {
        View content = activity.getLayoutInflater()
                .inflate(R.layout.dialog_message_panel, null, false);
        MaterialCardView iconCard = content.findViewById(R.id.dialog_panel_icon_card);
        ImageView icon = content.findViewById(R.id.dialog_panel_icon);
        TextView titleView = content.findViewById(R.id.dialog_panel_title);
        TextView messageView = content.findViewById(R.id.dialog_panel_message);
        View messageScroll = content.findViewById(R.id.dialog_panel_message_scroll);
        MaterialButton negative = content.findViewById(R.id.dialog_panel_negative);
        MaterialButton positive = content.findViewById(R.id.dialog_panel_positive);

        titleView.setText(title);
        if (android.text.TextUtils.isEmpty(message)) {
            messageScroll.setVisibility(View.GONE);
        } else {
            messageView.setText(message);
        }

        int iconResource;
        int accent;
        int container;
        switch (tone) {
            case SUCCESS:
                iconResource = R.drawable.ic_check;
                accent = host.resolveStatusColor(content, R.color.wuwa_success);
                container = host.resolveStatusColor(content, R.color.wuwa_success_container);
                break;
            case WARNING:
                iconResource = R.drawable.ic_warning;
                accent = host.resolveStatusColor(content, R.color.wuwa_warning);
                container = MaterialColors.getColor(
                        content,
                        com.google.android.material.R.attr.colorSecondaryContainer,
                        activity.getColor(R.color.wuwa_surface_container_high));
                break;
            case ERROR:
                iconResource = R.drawable.ic_warning;
                accent = MaterialColors.getColor(
                        content, android.R.attr.colorError,
                        activity.getColor(R.color.wuwa_error));
                container = MaterialColors.getColor(
                        content, com.google.android.material.R.attr.colorErrorContainer,
                        activity.getColor(R.color.wuwa_error_container));
                break;
            case INFO:
            default:
                iconResource = R.drawable.ic_info;
                accent = MaterialColors.getColor(
                        content, androidx.appcompat.R.attr.colorPrimary,
                        activity.getColor(R.color.wuwa_primary));
                container = MaterialColors.getColor(
                        content, com.google.android.material.R.attr.colorPrimaryContainer,
                        activity.getColor(R.color.wuwa_primary_container));
                break;
        }
        icon.setImageResource(iconResource);
        icon.setImageTintList(ColorStateList.valueOf(accent));
        iconCard.setCardBackgroundColor(container);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();
        if (negativeText == 0) {
            negative.setVisibility(View.GONE);
            ViewGroup.MarginLayoutParams positiveLayoutParams =
                    (ViewGroup.MarginLayoutParams) positive.getLayoutParams();
            positiveLayoutParams.setMarginStart(0);
            positive.setLayoutParams(positiveLayoutParams);
        } else {
            negative.setText(negativeText);
            negative.setOnClickListener(view -> dismissAnimated(dialog, negativeAction));
        }
        positive.setText(positiveText == 0 ? R.string.done : positiveText);
        if (destructive) {
            int error = MaterialColors.getColor(
                    content, android.R.attr.colorError,
                    activity.getColor(R.color.wuwa_error));
            int onError = MaterialColors.getColor(
                    content, com.google.android.material.R.attr.colorOnError,
                    activity.getColor(R.color.wuwa_on_primary));
            positive.setBackgroundTintList(ColorStateList.valueOf(error));
            positive.setTextColor(onError);
        }
        positive.setOnClickListener(view -> dismissAnimated(dialog, positiveAction));
        dialog.show();
        animateEntrance(dialog);
        return dialog;
    }

    public AlertDialog showChoice(
            CharSequence title,
            CharSequence description,
            CharSequence[] labels,
            CharSequence[] details,
            int[] icons,
            ChoiceAction choiceAction) {
        View content = activity.getLayoutInflater()
                .inflate(R.layout.dialog_choice_panel, null, false);
        TextView titleView = content.findViewById(R.id.dialog_choice_title);
        TextView descriptionView = content.findViewById(R.id.dialog_choice_description);
        LinearLayout list = content.findViewById(R.id.dialog_choice_list);
        titleView.setText(title);
        if (android.text.TextUtils.isEmpty(description)) {
            descriptionView.setVisibility(View.GONE);
        } else {
            descriptionView.setText(description);
        }
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(content)
                .create();
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            View row = activity.getLayoutInflater()
                    .inflate(R.layout.item_dialog_choice, list, false);
            ((TextView) row.findViewById(R.id.dialog_choice_label)).setText(labels[i]);
            TextView detail = row.findViewById(R.id.dialog_choice_detail);
            if (details != null && i < details.length
                    && !android.text.TextUtils.isEmpty(details[i])) {
                detail.setText(details[i]);
                detail.setVisibility(View.VISIBLE);
            }
            if (icons != null && i < icons.length && icons[i] != 0) {
                ((ImageView) row.findViewById(R.id.dialog_choice_icon)).setImageResource(icons[i]);
            } else {
                row.findViewById(R.id.dialog_choice_icon).setVisibility(View.GONE);
            }
            row.setOnClickListener(view ->
                    dismissAnimated(dialog, () -> choiceAction.onChoice(index)));
            list.addView(row);
        }
        content.findViewById(R.id.dialog_choice_cancel)
                .setOnClickListener(view -> dismissAnimated(dialog, null));
        dialog.show();
        animateEntrance(dialog);
        capScrollArea(content.findViewById(R.id.dialog_choice_scroll), 0.50f, 380);
        animateListChildren(list);
        return dialog;
    }

    public void dismissAnimated(Dialog dialog, Runnable afterDismiss) {
        if (dialog == null || !dialog.isShowing() || !host.animationsEnabled()
                || dialog.getWindow() == null) {
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
            if (afterDismiss != null && !host.destroyed()) afterDismiss.run();
            return;
        }
        View decor = dialog.getWindow().getDecorView();
        decor.animate().cancel();
        decor.animate()
                .alpha(0f)
                .scaleX(0.98f)
                .scaleY(0.98f)
                .translationY(host.dp(8))
                .setDuration(130L)
                .setInterpolator(host.exit())
                .withEndAction(() -> {
                    if (dialog.isShowing()) dialog.dismiss();
                    if (afterDismiss != null && !host.destroyed()) afterDismiss.run();
                })
                .start();
    }

    public void animateEntrance(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        host.applyAdaptiveDialogWindow(dialog);
        View decor = dialog.getWindow().getDecorView();
        UiAccessibility.apply(decor);
        InteractiveMotion.install(decor, host.animationsEnabled());
        if (!host.animationsEnabled()) return;
        decor.animate().cancel();
        decor.setAlpha(0f);
        decor.setScaleX(0.96f);
        decor.setScaleY(0.96f);
        decor.setTranslationY(host.dp(18));
        decor.post(() -> decor.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(260L)
                .setInterpolator(host.emphasized())
                .start());
        InteractiveMotion.revealContent(decor, host.dp(10), 75L);
    }

    public void capScrollArea(View scrollView, float screenFraction, int maxHeightDp) {
        if (scrollView == null || scrollView.getVisibility() == View.GONE) return;
        int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
        int cap = Math.min(host.dp(maxHeightDp),
                Math.max(host.dp(120), (int) (screenHeight * screenFraction)));
        scrollView.post(() -> {
            if (host.destroyed() || scrollView.getVisibility() == View.GONE) return;
            ViewGroup.LayoutParams params = scrollView.getLayoutParams();
            int measured = scrollView.getMeasuredHeight();
            if (measured <= 0 || measured > cap || params.height > cap) {
                params.height = cap;
                scrollView.setLayoutParams(params);
            }
        });
    }

    public void animateListChildren(LinearLayout list) {
        if (!host.animationsEnabled() || list == null) return;
        InteractiveMotion.revealContent(list, host.dp(10), 45L);
    }
}

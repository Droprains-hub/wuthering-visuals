package com.wuwa.config.manager.ui;

import android.animation.TimeInterpolator;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

/**
 * 交互动画补充：卡片入场错峰、按压回弹、数值跳动。
 *
 * <p>系统自带的页面切换只做了整页淡入，这里再给每个页面的卡片加错峰上浮，
 * 让常用页面切换时有层次；参数行、按钮加了按压缩放，点下去有“按到东西”的手感。</p>
 */
public final class MotionExtras {
    private static final TimeInterpolator OUT = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final TimeInterpolator OVERSHOOT = new PathInterpolator(0.34f, 1.4f, 0.64f, 1f);

    private MotionExtras() {}

    /** 让页面里的卡片依次淡入 + 上浮（最多 12 个，避免长列表拖慢）。 */
    public static void staggerCards(View page) {
        if (page == null) return;
        ViewGroup content = findContent(page);
        if (content == null) return;
        int count = Math.min(content.getChildCount(), 12);
        for (int index = 0; index < count; index++) {
            View child = content.getChildAt(index);
            child.animate().cancel();
            child.setAlpha(0f);
            child.setTranslationY(dp(child, 22f));
            child.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(index * 36L)
                    .setDuration(280L)
                    .setInterpolator(OUT)
                    .start();
        }
        for (int index = count; index < content.getChildCount(); index++) {
            content.getChildAt(index).setAlpha(1f);
        }
    }

    /** 按压反馈：按下缩到 0.97，抬起回弹；不拦截点击事件。 */
    public static void attachPressScale(View view) {
        if (view == null) return;
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    v.animate().scaleX(0.972f).scaleY(0.972f)
                            .setDuration(110L).setInterpolator(OUT).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().cancel();
                    v.animate().scaleX(1f).scaleY(1f)
                            .setDuration(240L).setInterpolator(OVERSHOOT).start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    /** 选中某一项时，让这一行轻微弹一下（1 → 1.03 → 1）。 */
    public static void pop(View view) {
        if (view == null) return;
        view.animate().cancel();
        view.setScaleX(0.97f);
        view.setScaleY(0.97f);
        view.animate().scaleX(1f).scaleY(1f)
                .setDuration(260L).setInterpolator(OVERSHOOT).start();
    }

    private static ViewGroup findContent(View page) {
        if (page instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) page;
            for (int index = 0; index < group.getChildCount(); index++) {
                View child = group.getChildAt(index);
                if (child instanceof ViewGroup
                        && child.getClass().getName().contains("ScrollView")) {
                    return (ViewGroup) child;
                }
            }
            return group;
        }
        return null;
    }

    private static float dp(View view, float value) {
        return value * view.getResources().getDisplayMetrics().density;
    }
}

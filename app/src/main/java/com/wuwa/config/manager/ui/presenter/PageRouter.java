package com.wuwa.config.manager.ui.presenter;

import android.view.View;
import android.animation.TimeInterpolator;

/**
 * 页面切换：显示目标页并把上一页淡出，处理首帧入场与"减少动画"开关。
 *
 * <p>原来这三个方法占着 MainActivity 60 多行，和配置/公告逻辑混在一起；
 * 抽出来后页面路由只依赖四个页面 View 与动画参数。</p>
 */
public final class PageRouter {

    public interface Animations {
        boolean enabled();

        int dp(int value);

        TimeInterpolator exit();

        TimeInterpolator emphasized();
    }

    private final View homePage;
    private final View configPage;
    private final View settingsPage;
    private final View licensesPage;
    private final Animations animations;

    private View current;

    public PageRouter(View homePage, View configPage, View settingsPage,
            View licensesPage, Animations animations) {
        this.homePage = homePage;
        this.configPage = configPage;
        this.settingsPage = settingsPage;
        this.licensesPage = licensesPage;
        this.animations = animations;
    }

    public View current() {
        return current;
    }

    public void show(View targetPage) {
        if (targetPage == null) return;
        if (current == null) {
            homePage.setVisibility(targetPage == homePage ? View.VISIBLE : View.GONE);
            configPage.setVisibility(targetPage == configPage ? View.VISIBLE : View.GONE);
            settingsPage.setVisibility(targetPage == settingsPage ? View.VISIBLE : View.GONE);
            licensesPage.setVisibility(targetPage == licensesPage ? View.VISIBLE : View.GONE);
            current = targetPage;
            animateInitial(targetPage);
            return;
        }
        if (current == targetPage) return;

        View outgoing = current;
        current = targetPage;
        outgoing.animate().cancel();
        targetPage.animate().cancel();
        if (!animations.enabled()) {
            outgoing.setVisibility(View.GONE);
            reset(outgoing, 1f, 0f);
            targetPage.setVisibility(View.VISIBLE);
            reset(targetPage, 1f, 0f);
            return;
        }
        outgoing.animate()
                .alpha(0f)
                .translationY(-animations.dp(6))
                .setDuration(120L)
                .setInterpolator(animations.exit())
                .withEndAction(() -> {
                    if (outgoing != current) outgoing.setVisibility(View.GONE);
                    reset(outgoing, 1f, 0f);
                })
                .start();
        targetPage.setVisibility(View.VISIBLE);
        targetPage.setAlpha(0f);
        targetPage.setScaleX(1f);
        targetPage.setScaleY(1f);
        targetPage.setTranslationX(0f);
        targetPage.setTranslationY(animations.dp(10));
        targetPage.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(35L)
                .setDuration(220L)
                .setInterpolator(animations.emphasized())
                .start();
    }

    private void animateInitial(View page) {
        if (!animations.enabled() || page == null) return;
        page.animate().cancel();
        page.setAlpha(0f);
        page.setTranslationY(animations.dp(10));
        page.post(() -> page.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(animations.emphasized())
                .start());
    }

    private static void reset(View view, float alpha, float translationY) {
        view.setAlpha(alpha);
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setTranslationX(0f);
        view.setTranslationY(translationY);
    }
}

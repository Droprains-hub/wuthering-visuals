package com.wuwa.config.manager.ui;

import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.navigation.NavigationBarView;

/**
 * Shared, accessibility-aware motion effects. The style is deliberately calm: short fades,
 * small vertical travel and at most a 2% press scale, so quick taps never look bouncy or jittery.
 */
public final class InteractiveMotion {
    /** Material standard easing for entering/moving content. */
    private static final PathInterpolator STANDARD =
            new PathInterpolator(0.2f, 0f, 0f, 1f);
    /** Accelerate-out for content that leaves the screen. */
    private static final PathInterpolator EXIT =
            new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);

    private InteractiveMotion() {}

    public static void install(View root, boolean animationsEnabled) {
        if (root == null) return;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                install(group.getChildAt(index), animationsEnabled);
            }
        }
        if (!animationsEnabled) return;
        if (root instanceof CapsuleChoiceGroup) {
            installToggleSelectionAnimation((CapsuleChoiceGroup) root);
        }
        if (isEligible(root)) installPressedAnimation(root);
    }

    private static boolean isEligible(View view) {
        return view.isClickable()
                && !(view instanceof android.widget.EditText)
                && !(view instanceof android.widget.CompoundButton)
                && !(view instanceof android.widget.SeekBar)
                && !(view instanceof CapsuleChoiceGroup)
                && !(view instanceof NavigationBarView)
                && !(view instanceof TextView && ((TextView) view).isTextSelectable());
    }

    @SuppressLint("ClickableViewAccessibility")
    private static void installPressedAnimation(View view) {
        // Returning false preserves Android's native click/accessibility dispatch.
        final float[] restingAlpha = {view.getAlpha()};
        view.setOnTouchListener((target, event) -> {
            if (!target.isEnabled()) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                restingAlpha[0] = target.getAlpha();
                float pressedScale = target instanceof MaterialCardView ? 0.99f : 0.97f;
                target.animate().cancel();
                target.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .alpha(Math.max(0.5f, restingAlpha[0] * 0.92f))
                        .setDuration(90L)
                        .setInterpolator(EXIT)
                        .start();
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                target.animate().cancel();
                target.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(restingAlpha[0])
                        .setDuration(200L)
                        .setInterpolator(STANDARD)
                        .start();
            }
            return false;
        });
    }

    private static void installToggleSelectionAnimation(CapsuleChoiceGroup group) {
        group.addOnCapsuleCheckedListener((capsuleGroup, checkedId, isChecked) -> {
            if (!isChecked) return;
            pulse(capsuleGroup.findViewById(checkedId));
        });
    }

    /** Fades and lifts content into place. Used for dialogs and freshly shown pages. */
    public static void revealContent(
            View root, float verticalDistance, long initialDelayMillis) {
        if (root == null) return;
        root.post(() -> {
            if (!root.isShown()) return;
            ViewGroup container = findContentContainer(root);
            if (container == null) return;
            int animatedIndex = 0;
            for (int index = 0; index < container.getChildCount(); index++) {
                View child = container.getChildAt(index);
                if (child.getVisibility() != View.VISIBLE) continue;
                child.animate().cancel();
                child.setAlpha(0f);
                child.setTranslationY(verticalDistance);
                long delay = initialDelayMillis + Math.min(animatedIndex, 8) * 26L;
                animatedIndex++;
                child.postDelayed(() -> {
                    if (!root.isShown()) {
                        resetTransform(child);
                        return;
                    }
                    child.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setDuration(260L)
                            .setInterpolator(STANDARD)
                            .withLayer()
                            .start();
                }, delay);
            }
        });
    }

    public static void animateNavigationEntrance(View navigation) {
        if (navigation == null) return;
        navigation.animate().cancel();
        navigation.setAlpha(0f);
        navigation.setTranslationY(dp(navigation, 12f));
        navigation.post(() -> navigation.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(300L)
                .setInterpolator(STANDARD)
                .withLayer()
                .start());
    }

    public static void animateNavigationSelection(NavigationBarView navigation, int itemId) {
        if (navigation == null) return;
        pulse(navigation.findViewById(itemId));
    }

    /** Small, quick response for a newly selected option or status badge. */
    public static void pulse(View view) {
        if (view == null || !view.isShown()) return;
        float restingAlpha = view.getAlpha();
        view.animate().cancel();
        view.animate()
                .scaleX(0.94f)
                .scaleY(0.94f)
                .alpha(Math.max(0.6f, restingAlpha * 0.85f))
                .setDuration(80L)
                .setInterpolator(EXIT)
                .withEndAction(() -> view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(restingAlpha)
                        .setDuration(220L)
                        .setInterpolator(STANDARD)
                        .start())
                .start();
    }

    public static void animateStatusChange(TextView view) {
        if (view == null || !view.isShown()) return;
        view.animate().cancel();
        view.setAlpha(0.55f);
        view.setTranslationY(dp(view, 3f));
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(STANDARD)
                .withLayer()
                .start();
    }

    public static void setVisible(
            View view, boolean visible, int hiddenVisibility, boolean animationsEnabled) {
        if (view == null) return;
        if (!animationsEnabled) {
            view.animate().cancel();
            resetTransform(view);
            view.setVisibility(visible ? View.VISIBLE : hiddenVisibility);
            return;
        }
        if (visible) {
            if (view.getVisibility() == View.VISIBLE) return;
            view.animate().cancel();
            view.setVisibility(View.VISIBLE);
            view.setAlpha(0f);
            view.setTranslationY(-dp(view, 6f));
            view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220L)
                    .setInterpolator(STANDARD)
                    .withLayer()
                    .start();
        } else {
            if (view.getVisibility() == hiddenVisibility) return;
            view.animate().cancel();
            view.animate()
                    .alpha(0f)
                    .translationY(-dp(view, 4f))
                    .setDuration(140L)
                    .setInterpolator(EXIT)
                    .withEndAction(() -> {
                        view.setVisibility(hiddenVisibility);
                        resetTransform(view);
                    })
                    .start();
        }
    }

    public static void swapViews(
            View outgoing, View incoming, float horizontalDistance, boolean animationsEnabled) {
        if (outgoing == null || incoming == null) return;
        if (!animationsEnabled) {
            outgoing.setVisibility(View.GONE);
            incoming.setVisibility(View.VISIBLE);
            resetTransform(outgoing);
            resetTransform(incoming);
            return;
        }
        outgoing.animate().cancel();
        incoming.animate().cancel();
        incoming.setVisibility(View.VISIBLE);
        incoming.setAlpha(0f);
        incoming.setTranslationX(horizontalDistance * 0.5f);
        outgoing.animate()
                .alpha(0f)
                .translationX(-horizontalDistance * 0.35f)
                .setDuration(130L)
                .setInterpolator(EXIT)
                .withEndAction(() -> {
                    outgoing.setVisibility(View.GONE);
                    resetTransform(outgoing);
                })
                .start();
        incoming.animate()
                .alpha(1f)
                .translationX(0f)
                .setStartDelay(30L)
                .setDuration(230L)
                .setInterpolator(STANDARD)
                .withLayer()
                .start();
    }

    public static void shake(View view) {
        if (view == null || !view.isShown()) return;
        view.animate().cancel();
        ObjectAnimator animator = ObjectAnimator.ofFloat(
                view,
                View.TRANSLATION_X,
                0f,
                -dp(view, 6f),
                dp(view, 5f),
                -dp(view, 3f),
                dp(view, 2f),
                0f);
        animator.setDuration(300L);
        animator.setInterpolator(STANDARD);
        animator.start();
    }

    private static ViewGroup findContentContainer(View root) {
        View current = root;
        for (int depth = 0; depth < 8 && current instanceof ViewGroup; depth++) {
            ViewGroup group = (ViewGroup) current;
            if (group.getChildCount() != 1) return group;
            current = group.getChildAt(0);
        }
        return current instanceof ViewGroup ? (ViewGroup) current : null;
    }

    private static void resetTransform(View view) {
        view.setAlpha(1f);
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setTranslationX(0f);
        view.setTranslationY(0f);
    }

    private static float dp(View view, float value) {
        return value * view.getResources().getDisplayMetrics().density;
    }
}

package com.wuwa.config.manager.ui;

import android.content.res.Resources;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;

import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;

/** Applies large-font-safe sizing and minimum accessibility touch targets. */
public final class UiAccessibility {
    private static final float LARGE_FONT_SCALE = 1.30f;

    private UiAccessibility() {}

    public static void apply(View root) {
        if (root == null) return;
        float fontScale = root.getResources().getConfiguration().fontScale;
        tune(root, fontScale);
    }

    private static void tune(View view, float fontScale) {
        if (view.isClickable()) {
            int minimumTouchTarget = dp(48);
            view.setMinimumWidth(Math.max(view.getMinimumWidth(), minimumTouchTarget));
            view.setMinimumHeight(Math.max(view.getMinimumHeight(), minimumTouchTarget));
            view.setFocusable(true);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        if (view instanceof TextView) {
            ((TextView) view).setIncludeFontPadding(true);
        }

        if (fontScale >= LARGE_FONT_SCALE) {
            makeLargeFontSafe(view);
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                tune(group.getChildAt(index), fontScale);
            }
        }
    }

    private static void makeLargeFontSafe(View view) {
        if (view instanceof TextView && !TextUtils.isEmpty(((TextView) view).getText())) {
            useContentHeightPreservingMinimum(view);
        }
        if (view instanceof ViewGroup
                && !(view instanceof ScrollView)
                && !(view instanceof NestedScrollView)
                && !(view instanceof RecyclerView)
                && !(view instanceof AbsListView)
                && containsVisibleText((ViewGroup) view)) {
            useContentHeightPreservingMinimum(view);
        }
        if (view instanceof MaterialButtonToggleGroup) {
            useContentHeightPreservingMinimum(view);
        }
        if (!(view instanceof MaterialButton)) return;

        MaterialButton button = (MaterialButton) view;
        useContentHeightPreservingMinimum(button);
        button.setSingleLine(false);
        button.setMaxLines(3);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setPadding(
                button.getPaddingLeft(),
                Math.max(button.getPaddingTop(), dp(8)),
                button.getPaddingRight(),
                Math.max(button.getPaddingBottom(), dp(8)));
    }

    private static boolean containsVisibleText(ViewGroup group) {
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (child.getVisibility() == View.GONE) continue;
            if (child instanceof TextView && !TextUtils.isEmpty(((TextView) child).getText())) {
                return true;
            }
            if (child instanceof ViewGroup && containsVisibleText((ViewGroup) child)) return true;
        }
        return false;
    }

    private static void useContentHeightPreservingMinimum(View view) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null || params.height <= 0) return;
        view.setMinimumHeight(Math.max(view.getMinimumHeight(), params.height));
        params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        view.setLayoutParams(params);
    }

    private static int dp(int value) {
        return Math.round(value * Resources.getSystem().getDisplayMetrics().density);
    }
}

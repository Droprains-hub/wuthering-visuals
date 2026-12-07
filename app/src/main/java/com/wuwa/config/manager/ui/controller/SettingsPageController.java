package com.wuwa.config.manager.ui.controller;

import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.navigationrail.NavigationRailView;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.ui.CapsuleChoiceGroup;

/** Owns the settings page skin state: 主题风格（极光 / MD3）与强调色。 */
public final class SettingsPageController {
    private static final String KEY_THEME_STYLE = "theme_style";
    private static final String KEY_ACCENT = "accent_color";

    public static final String THEME_AURORA = "aurora";
    public static final String THEME_MD3 = "md3";
    private static final String ACCENT_PURPLE = "purple";
    private static final String ACCENT_BLUE = "blue";
    private static final String ACCENT_GREEN = "green";
    private static final String ACCENT_ORANGE = "orange";

    private static final int COLOR_PURPLE = 0xFF6C4CE0;
    private static final int COLOR_BLUE = 0xFF2E7BE0;
    private static final int COLOR_GREEN = 0xFF0E9E74;
    private static final int COLOR_ORANGE = 0xFFD96A1E;

    private final AppCompatActivity activity;
    private final SharedPreferences preferences;

    public SettingsPageController(AppCompatActivity activity, SharedPreferences preferences) {
        this.activity = activity;
        this.preferences = preferences;
    }

    /** The app ships light only, so the day/night mode is pinned before the first inflate. */
    public static void prepareBeforeCreate(SharedPreferences preferences) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        String style = themeStyle(preferences);
        if (!THEME_MD3.equals(style) && !THEME_AURORA.equals(style)) {
            preferences.edit().putString(KEY_THEME_STYLE, THEME_AURORA).apply();
        }
    }

    public static String themeStyle(SharedPreferences preferences) {
        return THEME_MD3.equals(preferences.getString(KEY_THEME_STYLE, THEME_AURORA))
                ? THEME_MD3 : THEME_AURORA;
    }

    public static String accent(SharedPreferences preferences) {
        String stored = preferences.getString(KEY_ACCENT, ACCENT_PURPLE);
        if (ACCENT_BLUE.equals(stored) || ACCENT_GREEN.equals(stored)
                || ACCENT_ORANGE.equals(stored)) {
            return stored;
        }
        return ACCENT_PURPLE;
    }

    /** Theme overlay that swaps the accent palette; 0 means the default (purple) already applies. */
    public static int accentOverlay(SharedPreferences preferences) {
        switch (accent(preferences)) {
            case ACCENT_BLUE:
                return R.style.ThemeOverlay_WuWa_Accent_Blue;
            case ACCENT_GREEN:
                return R.style.ThemeOverlay_WuWa_Accent_Green;
            case ACCENT_ORANGE:
                return R.style.ThemeOverlay_WuWa_Accent_Orange;
            default:
                return 0;
        }
    }

    public void configureSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        // The window background carries the ambient gradient; keep the bars transparent so it
        // runs edge to edge instead of being cut off by two solid strips.
        activity.getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        activity.getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                activity.getWindow(), activity.getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(true);
        controller.setAppearanceLightNavigationBars(true);

        View root = activity.findViewById(R.id.main_root);
        final View navigation = activity.findViewById(R.id.bottom_navigation);
        final boolean navigationRail = navigation instanceof NavigationRailView;
        final ViewGroup.MarginLayoutParams navigationParams = navigation != null
                && navigation.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                ? (ViewGroup.MarginLayoutParams) navigation.getLayoutParams() : null;
        final int baseNavigationMarginBottom =
                navigationParams == null ? 0 : navigationParams.bottomMargin;
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            androidx.core.graphics.Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());
            if (navigationRail) {
                // A side rail keeps the page content inside the system bars.
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                // The floating bottom bar owns the navigation-bar inset, so it sits exactly one
                // small margin above the gesture area instead of floating far above it.
                view.setPadding(bars.left, bars.top, bars.right, 0);
                if (navigationParams != null) {
                    navigationParams.bottomMargin = baseNavigationMarginBottom + bars.bottom;
                    navigation.setLayoutParams(navigationParams);
                }
            }
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    public void bind(CapsuleChoiceGroup themeStyleGroup, LinearLayout accentRow) {
        bindAccents(accentRow);
    }



    private void bindAccents(LinearLayout row) {
        if (row == null) return;
        row.removeAllViews();
        String selected = accent(preferences);
        addAccentColumn(row, ACCENT_PURPLE, R.string.accent_purple, COLOR_PURPLE, selected);
        addAccentColumn(row, ACCENT_BLUE, R.string.accent_blue, COLOR_BLUE, selected);
        addAccentColumn(row, ACCENT_GREEN, R.string.accent_green, COLOR_GREEN, selected);
        addAccentColumn(row, ACCENT_ORANGE, R.string.accent_orange, COLOR_ORANGE, selected);
    }

    private void addAccentColumn(
            LinearLayout row,
            String accentId,
            int labelRes,
            int color,
            String selected) {
        boolean isSelected = accentId.equals(selected);
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        column.setPadding(0, dp(2), 0, dp(2));

        FrameLayout ring = new FrameLayout(activity);
        LinearLayout.LayoutParams ringParams =
                new LinearLayout.LayoutParams(dp(42), dp(42));
        ring.setLayoutParams(ringParams);
        GradientDrawable ringBackground = new GradientDrawable();
        ringBackground.setShape(GradientDrawable.OVAL);
        ringBackground.setColor(0x00000000);
        if (isSelected) {
            ringBackground.setStroke(dp(2), (color & 0x00FFFFFF) | 0x59000000);
        }
        ring.setBackground(ringBackground);

        View dot = new View(activity);
        FrameLayout.LayoutParams dotParams =
                new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER);
        dot.setLayoutParams(dotParams);
        GradientDrawable dotBackground = new GradientDrawable();
        dotBackground.setShape(GradientDrawable.OVAL);
        dotBackground.setColor(color);
        if (!isSelected) dotBackground.setStroke(dp(1), 0x14000000);
        dot.setBackground(dotBackground);
        ring.addView(dot);

        TextView label = new TextView(activity);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(6);
        label.setLayoutParams(labelParams);
        label.setText(labelRes);
        label.setTextSize(11f);
        label.setTextColor(isSelected
                ? (color & 0x00FFFFFF) | 0xFF000000
                : activity.getColor(R.color.wuwa_on_surface_variant));

        column.addView(ring);
        column.addView(label);
        column.setOnClickListener(view -> {
            if (accentId.equals(accent(preferences))) return;
            preferences.edit().putString(KEY_ACCENT, accentId).apply();
            activity.recreate();
        });
        row.addView(column);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}

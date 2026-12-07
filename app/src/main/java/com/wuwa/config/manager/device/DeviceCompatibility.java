package com.wuwa.config.manager.device;

import android.content.Context;
import android.os.Build;

import java.util.Locale;

/** Detects only the large-screen/tablet form factor used for launch confirmation. */
public final class DeviceCompatibility {
    private static final int TABLET_SMALLEST_WIDTH_DP = 600;

    private DeviceCompatibility() {}

    /** Uses Android's standard 600dp large-screen boundary with a model-name fallback. */
    public static boolean isTablet(Context context) {
        int smallestWidthDp = context == null
                ? 0 : context.getResources().getConfiguration().smallestScreenWidthDp;
        return isTablet(
                Build.MODEL,
                Build.PRODUCT,
                Build.DEVICE,
                smallestWidthDp);
    }

    static boolean isTablet(
            String model,
            String product,
            String device,
            int smallestWidthDp) {
        String productIdentity = normalize(model) + " "
                + normalize(product) + " " + normalize(device);
        return smallestWidthDp >= TABLET_SMALLEST_WIDTH_DP
                || containsWord(productIdentity, "pad")
                || containsWord(productIdentity, "tablet");
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean containsWord(String value, String word) {
        String normalized = normalize(value).replace('-', ' ').replace('_', ' ');
        for (String token : normalized.split("\\s+")) {
            if (word.equals(token)) return true;
        }
        return false;
    }
}

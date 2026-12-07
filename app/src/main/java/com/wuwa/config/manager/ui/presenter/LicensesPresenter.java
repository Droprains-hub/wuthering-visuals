package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wuwa.config.manager.R;

/**
 * 开源许可列表：数据与渲染都收在这里，MainActivity 只负责调用 populate()。
 *
 * <p>之前这段数据和 30 行 inflate 代码塞在 Activity 里，改动许可版本时要翻大半个文件。</p>
 */
public final class LicensesPresenter {

    /** 打开链接的能力由调用方提供，避免 Presenter 直接依赖 Activity 的网络策略。 */
    public interface LinkHandler {
        void open(String url);
    }

    private static final String[][] LICENSES = {
            {"AndroidX AppCompat", "1.7.1", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/appcompat"},
            {"AndroidX Activity", "1.8.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/activity"},
            {"AndroidX Annotation", "1.8.1", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/annotation"},
            {"AndroidX Arch Core", "2.2.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/arch-core"},
            {"AndroidX CardView", "1.0.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/cardview"},
            {"AndroidX Collection", "1.4.2", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/collection"},
            {"AndroidX Concurrent Futures", "1.1.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/concurrent"},
            {"AndroidX ConstraintLayout", "2.2.1", "The Android Open Source Project", "Apache License 2.0", "https://github.com/androidx/constraintlayout"},
            {"AndroidX Core", "1.16.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/core"},
            {"AndroidX CustomView", "1.2.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/customview"},
            {"AndroidX DrawerLayout", "1.1.1", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/drawerlayout"},
            {"AndroidX Emoji2", "1.3.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/emoji2"},
            {"AndroidX Fragment", "1.5.4", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/fragment"},
            {"AndroidX Graphics Shapes", "1.0.1", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/graphics"},
            {"AndroidX Lifecycle", "2.6.2", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/lifecycle"},
            {"AndroidX ProfileInstaller", "1.4.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/profileinstaller"},
            {"AndroidX RecyclerView", "1.2.1", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/recyclerview"},
            {"AndroidX SavedState", "1.2.1", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/savedstate"},
            {"AndroidX Startup", "1.1.1", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/startup"},
            {"AndroidX Transition", "1.5.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/transition"},
            {"AndroidX VectorDrawable", "1.1.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/vectordrawable"},
            {"AndroidX ViewPager", "1.0.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/viewpager"},
            {"AndroidX ViewPager2", "1.0.0", "The Android Open Source Project", "Apache License 2.0", "https://developer.android.com/jetpack/androidx/releases/viewpager2"},
            {"Material Components for Android", "1.14.0", "Google", "Apache License 2.0", "https://github.com/material-components/material-components-android"},
            {"Shizuku API & Provider", "13.1.5", "RikkaApps", "MIT License", "https://github.com/RikkaApps/Shizuku-API"},
            {"Kotlin Standard Library", "1.8.22", "JetBrains", "Apache License 2.0", "https://github.com/JetBrains/kotlin"},
            {"kotlinx.coroutines", "1.6.4", "JetBrains", "Apache License 2.0", "https://github.com/Kotlin/kotlinx.coroutines"},
            {"Guava ListenableFuture", "1.0", "Google", "Apache License 2.0", "https://github.com/google/guava"},
            {"Error Prone Annotations", "2.15.0", "Google", "Apache License 2.0", "https://github.com/google/error-prone"},
            {"JSpecify", "1.0.0", "JSpecify", "Apache License 2.0", "https://github.com/jspecify/jspecify"},
            {"JetBrains Annotations", "13.0", "JetBrains", "Apache License 2.0", "https://github.com/JetBrains/java-annotations"},
            {"desugar_jdk_libs", "2.1.5", "Google", "GPL-2.0 with Classpath Exception", "https://github.com/google/desugar_jdk_libs"},
            {"Noto Serif SC（界面标题字体子集）", "v36", "Google Noto Project", "SIL Open Font License 1.1", "https://fonts.google.com/noto/specimen/Noto+Serif+SC"}
    };

    private final Activity activity;
    private final LinkHandler linkHandler;

    public LicensesPresenter(Activity activity, LinkHandler linkHandler) {
        this.activity = activity;
        this.linkHandler = linkHandler;
    }

    public void populate() {
        LinearLayout container = activity.findViewById(R.id.licenses_container);
        if (container == null) return;
        container.removeAllViews();
        for (String[] license : LICENSES) {
            View item = activity.getLayoutInflater().inflate(
                    R.layout.item_open_source_license, container, false);
            ((TextView) item.findViewById(R.id.license_name)).setText(license[0]);
            ((TextView) item.findViewById(R.id.license_version)).setText(license[1]);
            ((TextView) item.findViewById(R.id.license_author)).setText(license[2]);
            ((TextView) item.findViewById(R.id.license_badge)).setText(license[3]);
            item.setOnClickListener(view -> linkHandler.open(license[4]));
            container.addView(item);
        }
    }
}

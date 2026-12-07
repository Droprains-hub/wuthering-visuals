package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.util.DisplayMetrics;
import android.widget.TextView;

import com.wuwa.config.manager.R;
import com.wuwa.config.manager.device.DeviceInformation;

import java.util.Locale;

/**
 * 首页「设备与游戏」卡片：机型 / CPU / 内存 / 屏幕 / 安卓版本。
 *
 * <p>这些代码原来散在 MainActivity 里，和权限、配置、公告逻辑混在一起；
 * 抽出来后设备信息相关改动（比如加新行、换单位）只碰这一个文件。</p>
 */
public final class DeviceInfoPresenter {

    private final Activity activity;
    private final TextView model;
    private final TextView processor;
    private final TextView memory;
    private final TextView screen;
    private final TextView system;

    public DeviceInfoPresenter(Activity activity) {
        this.activity = activity;
        this.model = activity.findViewById(R.id.device_model);
        this.processor = activity.findViewById(R.id.device_processor);
        this.memory = activity.findViewById(R.id.device_memory);
        this.screen = activity.findViewById(R.id.device_screen);
        this.system = activity.findViewById(R.id.device_system);
    }

    /** 填充静态硬件信息（进入首页或首次绑定时调用）。 */
    public void bind() {
        if (model == null) return;
        String unknownValue = activity.getString(R.string.unknown_value);
        model.setText(DeviceInformation.model(unknownValue));
        if (processor != null) {
            processor.setText(activity.getString(
                    R.string.device_processor_cores_format,
                    DeviceInformation.processorModel(unknownValue),
                    DeviceInformation.coreCount()));
        }
        refreshMemory();
        if (screen != null) {
            DisplayMetrics metrics = new DisplayMetrics();
            activity.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
            int longSide = Math.max(metrics.widthPixels, metrics.heightPixels);
            int shortSide = Math.min(metrics.widthPixels, metrics.heightPixels);
            int refreshRate = Math.max(1, Math.round(
                    activity.getWindowManager().getDefaultDisplay().getRefreshRate()));
            screen.setText(activity.getString(
                    R.string.device_screen_format, longSide, shortSide, refreshRate));
        }
        if (system != null) {
            system.setText(activity.getString(
                    R.string.android_version_detail, Build.VERSION.RELEASE, Build.VERSION.SDK_INT));
        }
    }

    /** 只刷新内存一行（内存会随使用变化）。 */
    public void refreshMemory() {
        if (memory == null) return;
        ActivityManager manager =
                (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager == null) return;
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        // 已用 = 总量 - 可用；显示成「已用 / 总量」，比只给总量更有参考价值。
        long usedBytes = Math.max(0L, info.totalMem - info.availMem);
        memory.setText(activity.getString(
                R.string.device_memory_usage_format,
                DeviceInformation.formatMemoryGigabytes(usedBytes, Locale.getDefault()),
                DeviceInformation.formatMemoryGigabytes(info.totalMem, Locale.getDefault())));
    }
}

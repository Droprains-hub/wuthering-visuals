package com.wuwa.config.manager.model;

import com.wuwa.config.manager.R;

import java.util.Arrays;
import java.util.List;

/**
 * 性能：帧率相关的开关（插帧、Vulkan）与渲染倍率。
 *
 * <p>插帧一次打开三套实现的开关（AFME = 高通 Adreno Frame Motion Engine、
 * MFRC = 运动帧率转换、KuroFI = 鸣潮自研插帧后处理），是否真的有帧取决于 GPU/驱动；
 * Vulkan 走 {@code r.Android.VulkanSetting}。</p>
 */
final class PerformanceParameters {
    private PerformanceParameters() {}

    static List<QualityParameter.Entry> entries() {
        return Arrays.asList(
                new QualityParameter.Entry(
                        "perf_frame_interpolation",
                        R.string.param_frame_interpolation,
                        QualityParameter.Group.PERFORMANCE,
                        new String[] {
                                "r.AFME.Enable",
                                "r.AFME.Kuro.Enable",
                                "r.MFRC.Enable",
                                "r.MFRC.Kuro.Enable",
                                "r.KuroFI.Enable",
                        },
                        new QualityTier[] {
                                new QualityTier("默认"),
                                new QualityTier("开启", "1", "1", "1", "1", "1"),
                        },
                        null, 1),
                new QualityParameter.Entry(
                        "perf_vulkan",
                        R.string.param_vulkan,
                        QualityParameter.Group.PERFORMANCE,
                        new String[] {"r.Android.VulkanSetting"},
                        new QualityTier[] {
                                new QualityTier("默认"),
                                new QualityTier("开启", "1"),
                        },
                        null, 0),
                new QualityParameter.Entry(
                        "perf_render_precision",
                        R.string.param_render_precision,
                        QualityParameter.Group.PERFORMANCE,
                        new String[] {"r.ScreenPercentage", "r.MobileContentScaleFactor"},
                        null,
                        new QualityParameter.SliderSpec(0.5f, 3.5f, 0.1f, 2.0f, "%.1f\u00d7", true, 2.0f),
                        -1));
    }
}

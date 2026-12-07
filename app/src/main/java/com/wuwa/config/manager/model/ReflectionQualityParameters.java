package com.wuwa.config.manager.model;

import com.wuwa.config.manager.R;

import java.util.Arrays;
import java.util.List;

/**
 * 高级画质 · 反射：
 * - 反射质量：SSR / 水面 / 平面反射 / SSGI / 捕获精度，19 颗（已移除地形反射开关）；
 * - 地形反射：单独一行，只控制 r.Mobile.EnableLandscapeSSR 开/关。
 */
final class ReflectionQualityParameters {
    private ReflectionQualityParameters() {}

    /** 顺序与每一档的 values 一一对应。 */
    private static final String[] CVARS = {
            "r.Mobile.SSR",
            "r.Mobile.WaterSSR",
            "r.Water.SingleLayer.SSR",
            "r.Water.SingleLayer.RTR",
            "r.SSR.Temporal",
            "r.SSR.Stencil",
            "r.SSR.HalfResSceneColor",
            "r.SSR.MaxRoughness",
            "r.Roughness.Max",
            "r.SSGI.Enable",
            "r.SSGI.HalfRes",
            "r.ReflectionCaptureResolution",
            "r.SkyLight.RealTimeReflectionCapture",
            "r.Kuro.PlanarReflection.MaxCountPerFrame",
            "r.Kuro.PlanarReflection.EnableGaussianPrefilter",
            "r.Mobile.WaterSSRStep",
            "r.Mobile.UseScreenPassSSR",
            "r.Mobile.SceneObjMobileSSR",
            "r.Mobile.SSRLowPrecisionDepth",
    };

    static List<QualityParameter.Entry> entries() {
        return Arrays.asList(
                new QualityParameter.Entry(
                        "reflection_quality",
                        R.string.param_reflection_quality,
                        QualityParameter.Group.ADVANCED,
                        CVARS,
                        new QualityTier[] {
                                new QualityTier("默认"),
                                new QualityTier("低",
                                        "1", "1", "1", "0", "0", "1", "1",
                                        "0.5", "0.15", "1", "1", "256", "1",
                                        "8", "1", "8", "1", "1", "1"),
                                new QualityTier("中",
                                        "1", "1", "1", "1", "1", "1", "0",
                                        "0.6", "0.12", "1", "1", "512", "1",
                                        "16", "1", "16", "1", "1", "1"),
                                new QualityTier("高",
                                        "1", "1", "1", "1", "1", "1", "0",
                                        "0.75", "0.06", "1", "0", "512", "1",
                                        "24", "1", "32", "1", "1", "0"),
                                new QualityTier("极致（谨慎）",
                                        "1", "1", "1", "1", "1", "1", "0",
                                        "0.9", "0.03", "1", "0", "1024", "1",
                                        "32", "1", "64", "1", "1", "0"),
                                new QualityTier("极限（谨慎）",
                                        "1", "1", "1", "1", "1", "1", "0",
                                        "1.0", "0.0", "1", "0", "1024", "1",
                                        "64", "1", "128", "1", "1", "0"),
                        },
                        null, 0),
                new QualityParameter.Entry(
                        "terrain_reflection",
                        R.string.param_terrain_reflection,
                        QualityParameter.Group.ADVANCED,
                        new String[] {"r.Mobile.EnableLandscapeSSR"},
                        new QualityTier[] {
                                new QualityTier("开", "1"),
                                new QualityTier("关", "0"),
                        },
                        null, 0));
    }
}

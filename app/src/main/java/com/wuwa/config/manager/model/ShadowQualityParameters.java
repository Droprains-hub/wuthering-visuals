package com.wuwa.config.manager.model;

import com.wuwa.config.manager.R;

import java.util.Arrays;
import java.util.List;

/**
 * 高级设置 · 阴影：
 * - 阴影质量：只保留 MaxResolution / MaxCSMResolution，默认 / 低 / 中；
 * - 阴影距离：单独一行，只改 r.Shadow.DistanceScale（2/4/6/8/10）。
 */
final class ShadowQualityParameters {
    private ShadowQualityParameters() {}

    static List<QualityParameter.Entry> entries() {
        return Arrays.asList(
                new QualityParameter.Entry(
                        "shadow_quality",
                        R.string.param_shadow_quality,
                        QualityParameter.Group.ADVANCED,
                        new String[] {
                                "r.Shadow.MaxResolution",
                                "r.Shadow.MaxCSMResolution",
                        },
                        new QualityTier[] {
                                new QualityTier("默认"),
                                new QualityTier("低", "2048", "2048"),
                                new QualityTier("中", "4096", "4096"),
                        },
                        null, 0),
                new QualityParameter.Entry(
                        "shadow_distance",
                        R.string.param_shadow_distance,
                        QualityParameter.Group.ADVANCED,
                        new String[] {"r.Shadow.DistanceScale"},
                        new QualityTier[] {
                                new QualityTier("默认"),
                                new QualityTier("低", "2.0"),
                                new QualityTier("中", "4.0"),
                                new QualityTier("高", "6.0"),
                                new QualityTier("极致（谨慎）", "8.0"),
                                new QualityTier("极限（谨慎）", "10.0"),
                        },
                        null, 0));
    }
}

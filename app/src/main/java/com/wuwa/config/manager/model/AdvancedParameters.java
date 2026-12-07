package com.wuwa.config.manager.model;

import com.wuwa.config.manager.R;

import java.util.Arrays;
import java.util.List;

/**
 * 高级设置 · 距离与植被：
 * 视野距离、综合渲染距离（植被/草地 LOD、静态网格 LOD、场景 LOD、世界分区加载半径）、
 * 植被质量（细节阈值、密度、草密度、Kuro 剔除距离）。
 *
 * <p>五档统一按「最小值 → 最大值」等分：低 / 中 / 高 / 极致 / 极限。</p>
 */
final class AdvancedParameters {
    private AdvancedParameters() {}

    private static final String[] TIERS = {"低", "中", "高", "极致（谨慎）", "极限（谨慎）"};

    static List<QualityParameter.Entry> entries() {
        return Arrays.asList(
                new QualityParameter.Entry(
                        "view_distance",
                        R.string.param_view_distance,
                        QualityParameter.Group.ADVANCED,
                        new String[] {"r.ViewDistanceScale"},
                        tiers(new String[] {"2.0"}, new String[] {"4.0"},
                                new String[] {"6.0"}, new String[] {"8.0"},
                                new String[] {"10.0"}),
                        null, 3),

                // 植被密度：单独一行；原“植被质量”已删除。
                new QualityParameter.Entry(
                        "foliage_density",
                        R.string.param_foliage_density,
                        QualityParameter.Group.ADVANCED,
                        new String[] {"foliage.DensityScale"},
                        tiers(
                                new String[] {"0.72"},
                                new String[] {"0.80"},
                                new String[] {"0.88"},
                                new String[] {"0.94"},
                                new String[] {"1.00"}),
                        null, 3),

                // 远景渲染：开=覆盖免Root高预设的 DeviceProfiles.ini；关=恢复原版。
                // 伪 key 只用于记录选择，不会写进 params.txt（下划线不匹配写入白名单）。
                new QualityParameter.Entry(
                        "far_render",
                        R.string.param_far_render,
                        QualityParameter.Group.ADVANCED,
                        new String[] {"__far_render"},
                        new QualityTier[] {
                                new QualityTier("开", "1"),
                                new QualityTier("关", "0"),
                        },
                        null, 0));
    }

    private static QualityTier[] tiers(String[]... rows) {
        QualityTier[] result = new QualityTier[rows.length + 1];
        result[0] = new QualityTier("默认");
        for (int index = 0; index < rows.length; index++) {
            result[index + 1] = new QualityTier(TIERS[index], rows[index]);
        }
        return result;
    }
}

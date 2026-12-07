package com.wuwa.config.manager.model;

import com.wuwa.config.manager.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Root 方案的可调画质项。
 *
 * <p>两种编辑器，对应参考设计：档位（低/中/高/极致/极限，一次写一组 CVar）与滑块
 * （渲染精度、锐化、色调曲线等连续值）。</p>
 */
public final class QualityParameter {

    public enum Group {
        PERFORMANCE(R.string.param_group_performance),
        PICTURE(R.string.param_group_picture),
        ADVANCED(R.string.param_group_advanced),
        MEMORY(R.string.param_group_memory);

        public final int labelRes;

        Group(int labelRes) {
            this.labelRes = labelRes;
        }
    }

    /** 滑块定义：范围、步长、默认值与显示格式。 */
    public static final class SliderSpec {
        public final float min;
        public final float max;
        public final float step;
        public final float defaultValue;
        /** C 风格格式，例如 "%.0f%%"、"%.2f"。 */
        public final String format;
        /** 写入时把滑块值 ×100（渲染精度：2.0× → 200）。 */
        public final boolean percentScale;
        /** 推荐值（在滑轨上标「推荐」），NaN 表示没有推荐。 */
        public final float recommended;

        public SliderSpec(float min, float max, float step, float defaultValue,
                String format, boolean percentScale) {
            this(min, max, step, defaultValue, format, percentScale, Float.NaN);
        }

        public SliderSpec(float min, float max, float step, float defaultValue,
                String format, boolean percentScale, float recommended) {
            this.min = min;
            this.max = max;
            this.step = step;
            this.defaultValue = defaultValue;
            this.format = format;
            this.percentScale = percentScale;
            this.recommended = recommended;
        }

        public String label(float value) {
            return String.format(java.util.Locale.US, format, value);
        }
    }

    public static final class Entry {
        public final String key;
        public final int labelRes;
        public final Group group;
        public final String[] cvarKeys;
        public final QualityTier[] tiers;
        /** 非空时用滑块编辑，tiers 可为空。 */
        public final SliderSpec slider;
        public final int defaultTier;

        Entry(String key, int labelRes, Group group,
                String[] cvarKeys, QualityTier[] tiers, SliderSpec slider, int defaultTier) {
            this.key = key;
            this.labelRes = labelRes;
            this.group = group;
            this.cvarKeys = cvarKeys;
            this.tiers = tiers;
            this.slider = slider;
            this.defaultTier = defaultTier;
        }

        public boolean isSlider() {
            return slider != null;
        }

        public boolean isExperimental() {
            return "shadow_quality".equals(key) || "shadow_distance".equals(key)
                    || "foliage_density".equals(key) || "far_render".equals(key);
        }

        public Map<String, String> valuesOf(int tier) {
            Map<String, String> values = new LinkedHashMap<>();
            QualityTier option = tiers[tier];
            // values 为空表示「关闭」：这一行不写任何 CVar。
            if (option.values.length == 0) return values;
            for (int index = 0; index < cvarKeys.length; index++) {
                values.put(cvarKeys[index], option.values[index]);
            }
            return values;
        }

        public String labelOf(int tier) {
            return tiers[tier].label;
        }

        public int tierOf(Map<String, String> stored) {
            if (stored == null || tiers == null) return -1;
            for (int tier = 0; tier < tiers.length; tier++) {
                QualityTier option = tiers[tier];
                if (option.values.length == 0) continue; // 关闭档没有值，不参与匹配
                boolean matches = true;
                for (int index = 0; index < cvarKeys.length && matches; index++) {
                    String value = stored.get(cvarKeys[index]);
                    matches = value != null && sameNumber(value, option.values[index]);
                }
                if (matches) return tier;
            }
            return -1;
        }

        /** 滑块当前值：没存过就取默认值。 */
        public float sliderValue(Map<String, String> stored) {
            if (slider == null) return 0f;
            String value = stored == null ? null : stored.get(cvarKeys[0]);
            if (value == null) return slider.defaultValue;
            try {
                float raw = Float.parseFloat(value);
                return slider.percentScale ? raw / 100f : raw;
            } catch (NumberFormatException error) {
                return slider.defaultValue;
            }
        }

        public Map<String, String> valuesOfSlider(float value) {
            Map<String, String> values = new LinkedHashMap<>();
            if (slider != null && slider.percentScale) {
                // r.ScreenPercentage 用百分比，r.MobileContentScaleFactor 用倍率（100 : 1）
                values.put(cvarKeys[0], String.valueOf(Math.round(value * 100f)));
                if (cvarKeys.length > 1) {
                    values.put(cvarKeys[1], trim(value));
                }
            } else {
                values.put(cvarKeys[0], trim(value));
            }
            return values;
        }
    }

    private static String trim(float value) {
        if (Math.abs(value - Math.round(value)) < 1e-4) {
            return String.valueOf(Math.round(value));
        }
        return String.format(java.util.Locale.US, "%.2f", value);
    }

    public static final List<Entry> ENTRIES;

    static {
        List<Entry> entries = new ArrayList<>();
        entries.addAll(PerformanceParameters.entries());
        entries.addAll(PictureParameters.entries());
        entries.addAll(ShadowQualityParameters.entries());
        entries.addAll(ReflectionQualityParameters.entries());
        entries.addAll(AdvancedParameters.entries());
        java.util.Map<String, Entry> byKey = new java.util.LinkedHashMap<>();
        for (Entry entry : entries) byKey.put(entry.key, entry);
        List<String> order = java.util.Arrays.asList(
                // 渲染与性能
                "perf_render_precision", "perf_frame_interpolation", "perf_vulkan",
                // 画面风格
                "picture_sharpen", "picture_color_min", "picture_color_max",
                // 高级设置参数
                "shadow_quality", "shadow_distance", "reflection_quality",
                "terrain_reflection", "view_distance",
                "foliage_density", "far_render");
        List<Entry> sorted = new ArrayList<>();
        for (String key : order) {
            Entry entry = byKey.remove(key);
            if (entry != null) sorted.add(entry);
        }
        sorted.addAll(byKey.values());
        ENTRIES = Collections.unmodifiableList(sorted);
    }

    private QualityParameter() {}

    public static boolean isExperimentalOverride(String cvar) {
        for (Entry entry : ENTRIES) {
            if (!entry.isExperimental()) continue;
            for (String key : entry.cvarKeys) {
                if (key.equalsIgnoreCase(cvar)) return true;
            }
        }
        return false;
    }

    public static Entry find(String key) {
        for (Entry entry : ENTRIES) {
            if (entry.key.equals(key)) return entry;
        }
        return null;
    }

    /** 数值比较：params.txt 里 -1 与 -1.0 视为同一个值。 */
    static boolean sameNumber(String left, String right) {
        if (left.equals(right)) return true;
        try {
            return Math.abs(Double.parseDouble(left) - Double.parseDouble(right)) < 1e-4;
        } catch (NumberFormatException error) {
            return false;
        }
    }
}

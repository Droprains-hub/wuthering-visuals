package com.wuwa.config.manager.model;

import com.wuwa.config.manager.R;

import java.util.Arrays;
import java.util.List;

/**
 * 画面风格：色调曲线（暗部 / 高光）。
 *
 * <p>已按 UTF-16LE 核对：本作引擎只有 {@code r.Color.Min} 与 {@code r.Color.Max}，
 * <b>没有</b> {@code r.Color.Mid}，所以参考设计的三段曲线这里只能给两段。</p>
 */
final class PictureParameters {
    private PictureParameters() {}

    static List<QualityParameter.Entry> entries() {
        return Arrays.asList(
                new QualityParameter.Entry(
                        "picture_sharpen",
                        R.string.param_sharpen,
                        QualityParameter.Group.PICTURE,
                        new String[] {"r.Tonemapper.Sharpen"},
                        null,
                        new QualityParameter.SliderSpec(0f, 0.8f, 0.02f, 0.10f, "%.2f", false),
                        -1),
                new QualityParameter.Entry(
                        "picture_color_min",
                        R.string.param_color_min,
                        QualityParameter.Group.PICTURE,
                        new String[] {"r.Color.Min"},
                        null,
                        new QualityParameter.SliderSpec(0f, 2f, 0.05f, 0f, "%.2f", false),
                        -1),
                new QualityParameter.Entry(
                        "picture_color_max",
                        R.string.param_color_max,
                        QualityParameter.Group.PICTURE,
                        new String[] {"r.Color.Max"},
                        null,
                        new QualityParameter.SliderSpec(0.6f, 4.8f, 0.1f, 1.2f, "%.2f", false),
                        -1));
    }
}

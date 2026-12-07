package com.wuwa.config.manager.model;

/**
 * 一个档位：显示名 + 该档位要写入的一组 CVar 值。
 *
 * <p>档位化的目的与参考设计一致：用户看到的是「低 / 中 / 高 / 极致 / 极限」，
 * 背后是一组互相关联的 CVar 一次性下发，避免逐项调参出现"阴影分辨率上去了但阴影距离没变"这种半吊子状态。</p>
 */
public final class QualityTier {
    public final String label;
    public final String[] values;

    public QualityTier(String label, String... values) {
        this.label = label;
        this.values = values;
    }
}

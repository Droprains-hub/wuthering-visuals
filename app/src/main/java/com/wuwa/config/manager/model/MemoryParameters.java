package com.wuwa.config.manager.model;

import java.util.Collections;
import java.util.List;

/**
 * 纹理池 / 纹理 Mip / 全图流送已合并进“综合渲染距离”，这里不再提供独立行；
 * 保留空实现是为了避免改动其它引用点。
 */
final class MemoryParameters {
    private MemoryParameters() {}

    static List<QualityParameter.Entry> entries() {
        return Collections.emptyList();
    }
}

package com.wuwa.config.manager.model;

import java.util.HashMap;
import java.util.Map;

/**
 * 角色 Pawn 类名 → 中文名。
 *
 * <p>原生层发布的是 Pawn 的类名（例如 {@code BP_Shouanren_C}），这是每个角色固定的标识。
 * 未收录的角色回退为去掉 {@code BP_} 前缀与 {@code _C} 后缀的类名。</p>
 */
public final class CharacterNames {
    private static final Map<String, String> NAMES = new HashMap<>();

    static {
        NAMES.put("BP_Shouanren_C", "守岸人");
        NAMES.put("BP_Aimisi_C", "爱弥斯");
        NAMES.put("BP_Daniya_C", "达妮亚");
    }

    private CharacterNames() {
    }

    public static String display(String className) {
        if (className == null) return "";
        String trimmed = className.trim();
        if (trimmed.isEmpty()) return "";
        String known = NAMES.get(trimmed);
        if (known != null) return known;
        String fallback = trimmed;
        if (fallback.startsWith("BP_")) fallback = fallback.substring(3);
        if (fallback.endsWith("_C")) fallback = fallback.substring(0, fallback.length() - 2);
        return fallback;
    }
}

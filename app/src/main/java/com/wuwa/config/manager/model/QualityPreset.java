package com.wuwa.config.manager.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Built-in quality tiers.
 *
 * <p>Three tiers ship their own Engine.ini, DeviceProfiles.ini and UE4CommandLine.txt;
 * GameUserSettings.ini is shared from common/ and written for every tier. The old four-tier
 * build's Low was removed, old Medium became Low, old High became Medium, and old Extreme
 * became High.</p>
 */
public enum QualityPreset {
    LOW("low", "低", true),
    MEDIUM("medium", "中", true),
    HIGH("high", "高", true);

    private static final String ASSET_ROOT = "presets";

    private final String id;
    private final String displayName;
    private final boolean available;

    QualityPreset(String id, String displayName, boolean available) {
        this.id = id;
        this.displayName = displayName;
        this.available = available;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isAvailable() {
        return available;
    }

    /** Tiers that ship assets; every other tier must be ignored by the asset pipeline. */
    public static List<QualityPreset> availableValues() {
        List<QualityPreset> result = new ArrayList<>();
        for (QualityPreset preset : values()) {
            if (preset.available) result.add(preset);
        }
        return Collections.unmodifiableList(result);
    }

    public String getAssetDirectory() {
        return ASSET_ROOT + "/" + id;
    }

    public static QualityPreset fromId(String id) {
        // The four-tier build stored "extreme" for the old top tier; keep that selection
        // on the new top tier instead of dropping back to Medium.
        if ("extreme".equals(id)) return HIGH;
        if (id != null) {
            for (QualityPreset preset : values()) {
                if (preset.id.equals(id) && preset.available) return preset;
            }
        }
        return MEDIUM;
    }
}

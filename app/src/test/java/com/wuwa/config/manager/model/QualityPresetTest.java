package com.wuwa.config.manager.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class QualityPresetTest {
    @Test
    public void storedTierIdsResolveToSelectableTiers() {
        assertEquals("presets/low", QualityPreset.LOW.getAssetDirectory());
        assertEquals(QualityPreset.LOW, QualityPreset.fromId("low"));
        assertEquals(QualityPreset.MEDIUM, QualityPreset.fromId("medium"));
        assertEquals(QualityPreset.HIGH, QualityPreset.fromId("high"));
        assertEquals(QualityPreset.HIGH, QualityPreset.fromId("extreme"));
        assertEquals(QualityPreset.MEDIUM, QualityPreset.fromId(null));
        assertEquals(QualityPreset.MEDIUM, QualityPreset.fromId("unknown"));
    }

    @Test
    public void allThreeTiersShipAssets() {
        assertEquals(3, QualityPreset.availableValues().size());
        assertTrue(QualityPreset.LOW.isAvailable());
        assertTrue(QualityPreset.MEDIUM.isAvailable());
        assertTrue(QualityPreset.HIGH.isAvailable());
    }
}

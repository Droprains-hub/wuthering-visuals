package com.wuwa.config.manager.model;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class QualityParameterTest {
    @Test
    public void experimentalRowsRejectLegacyOverrides() {
        for (String key : new String[]{"shadow_quality", "shadow_distance", "foliage_density", "far_render"}) {
            QualityParameter.Entry entry = QualityParameter.find(key);
            assertTrue(entry.isExperimental());
            for (String cvar : entry.cvarKeys) {
                assertTrue(QualityParameter.isExperimentalOverride(cvar));
            }
        }
        assertTrue(QualityParameter.isExperimentalOverride("r.shadow.maxresolution"));
        assertFalse(QualityParameter.find("reflection_quality").isExperimental());
        assertFalse(QualityParameter.isExperimentalOverride("r.ViewDistanceScale"));
    }
}

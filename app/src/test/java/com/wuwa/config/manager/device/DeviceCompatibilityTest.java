package com.wuwa.config.manager.device;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class DeviceCompatibilityTest {
    @Test
    public void allTabletBrandsAreDetectedByScreenClass() {
        assertTrue(DeviceCompatibility.isTablet(
                "Galaxy Tab S10", "gts10", "gts10", 800));
        assertTrue(DeviceCompatibility.isTablet(
                "HUAWEI MatePad", "bah", "bah", 600));
    }

    @Test
    public void tabletNameFallbackWorksWithoutScreenClass() {
        assertTrue(DeviceCompatibility.isTablet(
                "Lenovo Tab P12", "tablet", "tb370", 0));
        assertFalse(DeviceCompatibility.isTablet(
                "Xiaomi 15", "mi_phone", "phone", 411));
    }
}

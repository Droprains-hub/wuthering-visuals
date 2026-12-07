package com.wuwa.config.manager.data;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class ConfigRepositoryFrameRateScriptTest {
    @Test
    public void targetIsWrittenBeforeEnablingFrameRate() {
        String script = ConfigRepository.frameRateSettingsScript("/data/local/tmp/wuwa", true, 144);
        assertTrue(script.endsWith("write_setting targetfps 144\nwrite_setting native120 1\n"));
        assertTrue(script.contains("WUWA_HOOK_VERIFY_FAILED"));
    }

    @Test
    public void disablingFrameRateDoesNotDependOnTheQualityHook() {
        String script = ConfigRepository.frameRateSettingsScript("/data/local/tmp/wuwa", false, 500);
        assertTrue(script.endsWith("write_setting targetfps 120\nwrite_setting native120 0\n"));
    }
}

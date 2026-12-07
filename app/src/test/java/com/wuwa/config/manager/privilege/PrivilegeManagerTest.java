package com.wuwa.config.manager.privilege;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class PrivilegeManagerTest {
    @Test
    public void parsesCompatibilityCompletionMarkerAndExitCode() throws Exception {
        String marker = "__WUWA_DONE_test__";
        ShellResult parsed = PrivilegeManager.parseMarkedShizukuResult(
                new ShellResult(0, "first line\n7" + marker + "\n", "failure detail"),
                marker);

        assertEquals(7, parsed.getExitCode());
        assertEquals("first line", parsed.getStdout());
        assertEquals("failure detail", parsed.getStderr());
    }

    @Test(expected = java.io.IOException.class)
    public void rejectsMissingCompatibilityCompletionMarker() throws Exception {
        PrivilegeManager.parseMarkedShizukuResult(
                new ShellResult(0, "incomplete", ""),
                "__WUWA_DONE_missing__");
    }
}

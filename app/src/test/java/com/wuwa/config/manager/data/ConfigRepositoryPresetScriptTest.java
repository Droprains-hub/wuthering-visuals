package com.wuwa.config.manager.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.wuwa.config.manager.model.GameServer;

import org.junit.Test;

public final class ConfigRepositoryPresetScriptTest {
    private static final GameServer SERVER = GameServer.CHINA_OFFICIAL;
    private static final String SOURCE = "/data/local/tmp/wuwa staging";

    private static String script(boolean fullPreset) {
        return PresetInstallScript.build(SERVER.getPackageName(), SOURCE,
                fullPreset ? SERVER.getConfigDirectory() : null, SERVER.getClientDirectory());
    }

    @Test
    public void launchAndReplacementShareTheSamePermissionAndRollbackLogic() {
        String fullPreset = script(true);
        String launch = script(false);
        assertTrue(fullPreset.contains("set -- \"$TARGET/Engine.ini\""));
        assertTrue(launch.contains("set -- \"$CLIENT/UE4CommandLine.txt\""));
        assertTrue(launch.contains("SOURCE='" + SOURCE + "'"));
        assertFalse(launch.contains("Engine.ini"));
        assertEquals(fullPreset.substring(fullPreset.indexOf("fail()")),
                launch.substring(launch.indexOf("fail()")));
    }

    @Test
    public void rejectedChmodDoesNotAbortAReadableLaunchFile() {
        String launch = script(false);
        assertTrue(launch.contains("chmod 0444 \"$sibling.new\" 2>/dev/null || true"));
        assertTrue(launch.contains("readable_for_game \"$sibling.new\" || fail"));
        assertTrue(launch.contains("0$mode & 0400"));
        assertTrue(launch.contains("0$mode & 0004"));
        assertFalse(launch.contains("WUWA_LAUNCH_READ_ONLY_FAILED"));
    }

    @Test
    public void replacementBacksUpBeforeWritingAndValidatesAllDestinations() {
        String script = script(true);
        assertTrue(script.indexOf("cat \"$dest\" > \"$WORK/$name.before\"")
                < script.indexOf("cat \"$src\" > \"$dest\""));
        assertTrue(script.indexOf("mv -f -- \"$dest\" \"$sibling.old\"")
                < script.indexOf("mv -f -- \"$sibling.new\" \"$dest\""));
        assertTrue(script.contains("trap 'finish \"$?\"' EXIT"));
        assertTrue(script.contains("done < \"$WORK/destinations\""));
        assertTrue(script.contains("cmp -s \"$SOURCE/$name\" \"$dest\""));
    }
}

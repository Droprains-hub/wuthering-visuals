package com.wuwa.config.manager.data;

import android.content.Context;
import com.wuwa.config.manager.model.GameServer;
import com.wuwa.config.manager.model.QualityParameter;
import com.wuwa.config.manager.model.QualityPreset;
import com.wuwa.config.manager.diagnostics.AppLogger;
import com.wuwa.config.manager.privilege.PrivilegeManager;
import com.wuwa.config.manager.privilege.ShellEscaper;
import com.wuwa.config.manager.privilege.ShellResult;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.text.SimpleDateFormat;
import java.nio.charset.StandardCharsets;

public final class ConfigRepository {
    public static final String ENGINE_FILE = "Engine.ini";
    public static final String DEVICE_PROFILE_FILE = "DeviceProfiles.ini";
    public static final String GAME_USER_SETTINGS_FILE = "GameUserSettings.ini";
    public static final String COMMAND_LINE_FILE = "UE4CommandLine.txt";
    public static final String HOOK_DIRECTORY_NAME = "wuwa_hook";
    public static final String HOOK_MODE_FILE = "mode";
    public static final String HOOK_PARAMS_FILE = "params.txt";
    public static final String HOOK_STATE_FILE = "state.txt";
    public static final String HOOK_NATIVE_120_FILE = "native120";
    public static final String HOOK_ANTI_FADE_FILE = "anti_fade";
    public static final String HOOK_ANTI_FADE_GLOBAL_FILE = "anti_fade_global";
    public static final String HOOK_ANTI_FADE_CHAR_FILE = "anti_fade_char";
    public static final String HOOK_CURRENT_CHAR_FILE = "current_char";
    public static final String HOOK_CHAR_LIST_FILE = "char_list";
    public static final String HOOK_TARGET_FPS_FILE = "targetfps";
    public static final String HOOK_MODE_EXTREME = "extreme";
    public static final String HOOK_MODE_LIMIT = "limit";
    private static final String LEGACY_DEVICE_PROFILE_FILE = "DeviceProfile.ini";
    /** Every file a tier may own; used to clean stale working copies during upgrades. */
    private static final String[] ALL_PRESET_FILES = {
            ENGINE_FILE, DEVICE_PROFILE_FILE, GAME_USER_SETTINGS_FILE, COMMAND_LINE_FILE
    };
    /** Every tier owns Engine.ini, DeviceProfiles.ini, GameUserSettings.ini and UE4CommandLine.txt. */
    private static final String[] PRESET_FILES = {
            ENGINE_FILE, DEVICE_PROFILE_FILE, GAME_USER_SETTINGS_FILE, COMMAND_LINE_FILE
    };

    private static String[] presetFiles(QualityPreset preset) {
        return PRESET_FILES;
    }

    private static boolean ownsPresetFile(QualityPreset preset, String fileName) {
        for (String owned : presetFiles(preset)) {
            if (owned.equals(fileName)) return true;
        }
        return false;
    }

    /** GameUserSettings is shared under common/; every other file is owned by the tier. */
    private static String presetAssetPath(QualityPreset preset, String fileName) {
        return GAME_USER_SETTINGS_FILE.equals(fileName)
                ? EncryptedConfigAssets.commonAssetPath(fileName)
                : EncryptedConfigAssets.presetAssetPath(preset, fileName);
    }
    private static final String PRESET_PLACEHOLDER_MARKER =
            "WUWA_CONFIG_PRESET_PLACEHOLDER";

    private static final int NORMAL_TIMEOUT_SECONDS = 30;
    private static final int COPY_TIMEOUT_SECONDS = 300;
    private static final int BINDER_CHUNK_BYTES = 192 * 1024;
    private static final long MAX_PRESET_BYTES = 8L * 1024L * 1024L;

    private final Context appContext;
    private final PrivilegeManager privilegeManager;
    private final File presetDirectory;

    public ConfigRepository(Context context, PrivilegeManager privilegeManager) {
        this.appContext = context.getApplicationContext();
        this.privilegeManager = privilegeManager;
        this.presetDirectory = new File(appContext.getFilesDir(), "preset");
    }

    /** Authenticates and decrypts all build-generated quality tiers into private storage. */
    public boolean preparePresets() {
        if (!presetDirectory.isDirectory() && !presetDirectory.mkdirs()) {
            invalidateWorkingPresets();
            return false;
        }

        try {
            for (QualityPreset preset : QualityPreset.availableValues()) {
                File workingDirectory = getPresetDirectory(preset);
                if (!workingDirectory.isDirectory() && !workingDirectory.mkdirs()) {
                    throw new IOException("无法创建工作预设目录：" + preset.getDisplayName());
                }
                // Drop files a previous build left in this tier but which it no longer owns.
                for (String fileName : ALL_PRESET_FILES) {
                    if (ownsPresetFile(preset, fileName)) continue;
                    new File(workingDirectory, fileName).delete();
                    new File(workingDirectory, fileName + ".tmp").delete();
                }
                for (String fileName : presetFiles(preset)) {
                    copyEncryptedAssetAtomically(
                            presetAssetPath(preset, fileName),
                            new File(workingDirectory, fileName));
                }
                new File(workingDirectory, LEGACY_DEVICE_PROFILE_FILE).delete();
            }
            return allPresetsReady();
        } catch (IOException error) {
            AppLogger.error("Preset", "内置加密配置解密或校验失败", error);
            invalidateWorkingPresets();
            return false;
        }
    }

    public boolean presetsReady(QualityPreset preset) {
        if (preset == null || !preset.isAvailable()) return false;
        File directory = getPresetDirectory(preset);
        for (String fileName : presetFiles(preset)) {
            if (!usablePreset(new File(directory, fileName))) return false;
        }
        return true;
    }

    public boolean hasEmptyPresetFile(QualityPreset preset) {
        if (preset == null || !preset.isAvailable()) return false;
        File directory = getPresetDirectory(preset);
        for (String fileName : presetFiles(preset)) {
            if (new File(directory, fileName).length() == 0L) return true;
        }
        return false;
    }

    public void replace(GameServer server, QualityPreset preset) throws OperationException {
        requirePresets(preset);
        forceStopAndWait(server, "替换配置前关闭游戏");

        if (privilegeManager.isUsingRoot()) {
            replaceFromPrivateDirectoryWithRoot(server, preset);
        } else {
            replaceThroughShizukuStaging(server, preset);
        }
    }

    /**
     * 清除本软件写入的修改：注入的启动参数、三份配置文件与 Root 方案的注入目录。
     * 游戏下次启动会按默认设置重建配置，因此调用前必须让用户确认。
     */
    public void clearModifications(GameServer server) throws OperationException {
        forceStopAndWait(server, "清除修改前关闭游戏");
        String config = server.getConfigDirectory();
        String client = server.getClientDirectory();
        String hookDir = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script =
                "CONFIG=" + q(config) + "\n" +
                "CLIENT=" + q(client) + "\n" +
                "HOOK=" + q(hookDir) + "\n" +
                "rm -f \"$CLIENT/" + COMMAND_LINE_FILE + "\" 2>/dev/null\n" +
                "for f in " + ENGINE_FILE + " " + DEVICE_PROFILE_FILE + " "
                + GAME_USER_SETTINGS_FILE + "; do\n" +
                "  rm -f \"$CONFIG/$f\" 2>/dev/null\n" +
                "done\n" +
                "rm -rf \"$HOOK\" 2>/dev/null\n" +
                "exit 0\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS + 4, "清除修改");
    }

    public void forceStop(GameServer server) throws OperationException {
        forceStopAndWait(server, "强制关闭游戏");
    }

    private void forceStopAndWait(GameServer server, String operation)
            throws OperationException {
        String script =
                "PKG=" + q(server.getPackageName()) + "\n" +
                "am force-stop \"$PKG\" >/dev/null 2>&1 || { " +
                "echo WUWA_FORCE_STOP_FAILED >&2; exit 74; }\n" +
                "i=0\n" +
                "while [ \"$i\" -lt 8 ]; do\n" +
                "  pidof \"$PKG\" >/dev/null 2>&1 || exit 0\n" +
                "  sleep 1\n" +
                "  i=$((i+1))\n" +
                "done\n" +
                "echo WUWA_GAME_STILL_RUNNING >&2\n" +
                "exit 75\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS + 10, operation);
    }


    /**
     * Reads the SELinux state through the privileged shell. Empty when the shell is not usable or
     * prints something unexpected, so callers can fall back to a placeholder.
     */
    public String selinuxMode() {
        try {
            ShellResult result = execute(
                    "getenforce 2>/dev/null || cat /sys/fs/selinux/enforce 2>/dev/null",
                    null,
                    10,
                    "读取 SELinux 状态");
            String value = result.getStdout().trim();
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.contains("enforcing") || value.startsWith("1")) return "Enforcing";
            if (lower.contains("permissive") || value.startsWith("0")) return "Permissive";
            if (lower.contains("disabled")) return "Disabled";
            return "";
        } catch (Exception error) {
            AppLogger.warn("Device", "读取 SELinux 状态失败：" + safeMessage(error));
            return "";
        }
    }

    /**
     * Installs the selected preset's launch file. The game is force-stopped first so the next
     * launch picks up the new resolution and rendering switches.
     */
    public void prepareLaunchCommandLine(GameServer server, QualityPreset preset)
            throws OperationException {
        QualityPreset selected = preset == null || !preset.isAvailable()
                ? QualityPreset.MEDIUM : preset;
        requirePresets(selected);
        File commandLine = getWorkingPresetFile(selected, COMMAND_LINE_FILE);
        if (!commandLine.isFile() || commandLine.length() == 0L) {
            throw new OperationException("启动文件缺失，请重新安装 App 后重试");
        }
        forceStopAndWait(server, "写入启动参数前关闭游戏");
        if (privilegeManager.isUsingRoot()) {
            execute(
                    PresetInstallScript.build(
                            server.getPackageName(), commandLine.getParent(), null,
                            server.getClientDirectory()),
                    null,
                    NORMAL_TIMEOUT_SECONDS + 4,
                    "写入启动参数");
        } else {
            installCommandLineThroughShizuku(server, commandLine);
        }
    }

    private void installCommandLineThroughShizuku(GameServer server, File commandLine)
            throws OperationException {
        String token = UUID.randomUUID().toString().replace("-", "");
        String staging = "/data/local/tmp/wuwa_launch_" + token;
        String staged = staging + "/" + COMMAND_LINE_FILE;
        try {
            execute(
                    "umask 077; rm -rf -- " + q(staging) + " && mkdir -p " + q(staging),
                    null,
                    NORMAL_TIMEOUT_SECONDS,
                    "准备启动参数临时目录");
            stagePrivateFile(commandLine, staged);
            execute(
                    PresetInstallScript.build(
                            server.getPackageName(), staging, null, server.getClientDirectory()),
                    null,
                    NORMAL_TIMEOUT_SECONDS + 4,
                    "写入启动参数");
        } finally {
            try {
                privilegeManager.execute(
                        "rm -rf -- " + q(staging), null, NORMAL_TIMEOUT_SECONDS);
            } catch (Exception ignored) {
                // The random, private staging directory is best-effort cleanup only.
            }
        }
    }

    /** Counts running game processes; zero means the game is not currently running. */
    public int getRunningProcessCount(GameServer server) throws OperationException {
        String script =
                "PKG=" + q(server.getPackageName()) + "\n" +
                "if pidof \"$PKG\" >/dev/null 2>&1; then echo 1; else echo 0; fi\n";
        ShellResult result = execute(
                script, null, NORMAL_TIMEOUT_SECONDS, "读取游戏进程状态");
        try {
            return Math.max(0, Integer.parseInt(result.getStdout().trim()));
        } catch (NumberFormatException error) {
            throw new OperationException("读取游戏进程状态失败：Shell 返回格式无效", error);
        }
    }

    public SystemLoadSample sampleSystemLoad() throws OperationException {
        String script =
                "set -- $(head -n 1 /proc/stat)\n" +
                "CPU_USER=${2:-0}; CPU_NICE=${3:-0}; CPU_SYSTEM=${4:-0}; CPU_IDLE=${5:-0}\n" +
                "CPU_IOWAIT=${6:-0}; CPU_IRQ=${7:-0}; CPU_SOFTIRQ=${8:-0}; CPU_STEAL=${9:-0}\n" +
                "CPU_IDLE_ALL=$((CPU_IDLE + CPU_IOWAIT))\n" +
                "CPU_TOTAL=$((CPU_USER + CPU_NICE + CPU_SYSTEM + CPU_IDLE + CPU_IOWAIT + " +
                "CPU_IRQ + CPU_SOFTIRQ + CPU_STEAL))\n" +
                "GPU_ACTIVE=-1; GPU_TOTAL=-1; GPU_DIRECT=-1\n" +
                "if [ -r /sys/class/kgsl/kgsl-3d0/gpubusy ]; then\n" +
                "  set -- $(cat /sys/class/kgsl/kgsl-3d0/gpubusy 2>/dev/null)\n" +
                "  if [ \"${2:-0}\" -gt 0 ] 2>/dev/null; then " +
                "GPU_DIRECT=$((100 * ${1:-0} / ${2:-1})); fi\n" +
                "else\n" +
                "  set -- $(dumpsys gpu 2>/dev/null | sed -n '/^GPU work information/,$p' | " +
                "awk '$1 ~ /^[0-9]+$/ { a += $3; i += $4 } " +
                "END { printf \"%.0f %.0f\", a, a + i }')\n" +
                "  GPU_ACTIVE=${1:--1}; GPU_TOTAL=${2:--1}\n" +
                "fi\n" +
                "printf '%s %s %s %s %s\\n' \"$CPU_TOTAL\" \"$CPU_IDLE_ALL\" " +
                "\"$GPU_ACTIVE\" \"$GPU_TOTAL\" \"$GPU_DIRECT\"\n";
        ShellResult result = execute(
                script, null, NORMAL_TIMEOUT_SECONDS, "读取系统负载");
        String[] values = result.getStdout().trim().split("\\s+");
        if (values.length < 5) throw new OperationException("系统负载数据格式无效");
        try {
            return new SystemLoadSample(
                    Long.parseLong(values[0]),
                    Long.parseLong(values[1]),
                    Long.parseLong(values[2]),
                    Long.parseLong(values[3]),
                    Integer.parseInt(values[4]));
        } catch (NumberFormatException error) {
            throw new OperationException("系统负载数据无法解析", error);
        }
    }

    public static final class SystemLoadSample {
        public final long cpuTotal;
        public final long cpuIdle;
        public final long gpuActive;
        public final long gpuTotal;
        public final int gpuDirectPercent;

        public SystemLoadSample(
                long cpuTotal, long cpuIdle, long gpuActive, long gpuTotal,
                int gpuDirectPercent) {
            this.cpuTotal = cpuTotal;
            this.cpuIdle = cpuIdle;
            this.gpuActive = gpuActive;
            this.gpuTotal = gpuTotal;
            this.gpuDirectPercent = gpuDirectPercent;
        }
    }

    public void setForceQualityHookEnabled(GameServer server, boolean enabled)
            throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String value = enabled ? "1" : "0";
        String script =
                "DIR=" + q(directory) + "\n" +
                "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n" +
                "chmod 0777 \"$DIR\" 2>/dev/null || true\n" +
                "printf '%s' '" + value + "' > \"$DIR/enabled\" || { " +
                "echo WUWA_HOOK_WRITE_FAILED >&2; exit 91; }\n" +
                "chmod 0666 \"$DIR/enabled\" 2>/dev/null || true\n" +
                "VALUE=$(cat \"$DIR/enabled\" 2>/dev/null)\n" +
                "[ \"$VALUE\" = \"" + value + "\" ] || { " +
                "echo WUWA_HOOK_VERIFY_FAILED >&2; exit 92; }\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS, "写入画质增强开关");
    }

    /** Writes the selected LSPosed hook profile (extreme / limit). Read at game startup. */
    public void setForceQualityHookMode(GameServer server, String mode)
            throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String value = mode == null ? HOOK_MODE_EXTREME : mode.trim();
        if (!HOOK_MODE_EXTREME.equals(value) && !HOOK_MODE_LIMIT.equals(value)) {
            throw new OperationException("无效的画质档位");
        }
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script =
                "DIR=" + q(directory) + "\n" +
                "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n" +
                "chmod 0777 \"$DIR\" 2>/dev/null || true\n" +
                "printf '%s' '" + value + "' > \"$DIR/" + HOOK_MODE_FILE + "\" || { " +
                "echo WUWA_HOOK_WRITE_FAILED >&2; exit 91; }\n" +
                "chmod 0666 \"$DIR/" + HOOK_MODE_FILE + "\" 2>/dev/null || true\n" +
                "VALUE=$(cat \"$DIR/" + HOOK_MODE_FILE + "\" 2>/dev/null)\n" +
                "[ \"$VALUE\" = \"" + value + "\" ] || { " +
                "echo WUWA_HOOK_VERIFY_FAILED >&2; exit 92; }\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS, "写入画质档位");
    }

    /** Publishes both anti fade switches; the payload re-reads them while the game runs. */
    public void setAntiFade(GameServer server, boolean currentCharacter, boolean global)
            throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        execute(antiFadeScript(directory, currentCharacter, global), null, NORMAL_TIMEOUT_SECONDS,
                "写入反虚化开关");
    }

    static String antiFadeScript(String directory, boolean currentCharacter, boolean global) {
        return "DIR=" + q(directory) + "\n"
                + "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n"
                + """
                write_flag() {
                  printf '%s' "$2" > "$DIR/$1" || { echo "WUWA_HOOK_WRITE_FAILED:$1" >&2; exit 91; }
                  chmod a+r "$DIR/$1" 2>/dev/null || true
                  [ "$(cat "$DIR/$1")" = "$2" ] || { echo "WUWA_HOOK_VERIFY_FAILED:$1" >&2; exit 92; }
                }
                """
                + "write_flag " + HOOK_ANTI_FADE_FILE + " " + (currentCharacter ? "1" : "0") + "\n"
                + "write_flag " + HOOK_ANTI_FADE_GLOBAL_FILE + " " + (global ? "1" : "0") + "\n";
    }

    /** Empty value means the payload follows whichever character the player controls. */
    public void setAntiFadeCharacter(GameServer server, String className) throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String value = className == null || className.trim().isEmpty() ? "-" : className.trim();
        if (value.length() > 63) throw new OperationException("角色标识过长");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script = "DIR=" + q(directory) + "\n"
                + "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n"
                + "printf '%s' " + q(value) + " > \"$DIR/" + HOOK_ANTI_FADE_CHAR_FILE + "\" "
                + "|| { echo WUWA_HOOK_WRITE_FAILED >&2; exit 91; }\n"
                + "chmod a+r \"$DIR/" + HOOK_ANTI_FADE_CHAR_FILE + "\" 2>/dev/null || true\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS, "写入反虚化角色");
    }

    /** Class names the payload has seen so far, oldest first. */
    public String readCharacterList(GameServer server) throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script = "cat " + q(directory + "/" + HOOK_CHAR_LIST_FILE) + " 2>/dev/null || true\n";
        return execute(script, null, NORMAL_TIMEOUT_SECONDS, "读取角色清单").getStdout();
    }

    /** Reads the class name the payload published for the controlled character. */
    public String readCurrentCharacter(GameServer server) throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script = "cat " + q(directory + "/" + HOOK_CURRENT_CHAR_FILE)
                + " 2>/dev/null || true\n";
        ShellResult result = execute(script, null, NORMAL_TIMEOUT_SECONDS, "读取当前角色");
        String value = result.getStdout().trim();
        return value.length() > 63 ? value.substring(0, 63) : value;
    }

    /** Writes the frame-rate target before publishing the switch read by the game. */
    public void setForceQualityFrameRate(GameServer server, boolean enabled, int fps)
            throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        execute(frameRateSettingsScript(directory, enabled, fps), null, NORMAL_TIMEOUT_SECONDS,
                "同步原生帧率设置");
    }

    static String frameRateSettingsScript(String directory, boolean enabled, int fps) {
        int value = fps >= 30 && fps <= 360 ? fps : 120;
        return "DIR=" + q(directory) + "\n"
                + "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n"
                + """
                umask 022
                write_setting() {
                  printf '%s' "$2" > "$DIR/$1" || { echo "WUWA_HOOK_WRITE_FAILED:$1" >&2; exit 91; }
                  chmod a+r "$DIR/$1" 2>/dev/null || true
                  [ "$(cat "$DIR/$1")" = "$2" ] || { echo "WUWA_HOOK_VERIFY_FAILED:$1" >&2; exit 92; }
                }
                """
                + "write_setting " + HOOK_TARGET_FPS_FILE + " " + value + "\n"
                + "write_setting " + HOOK_NATIVE_120_FILE + " " + (enabled ? "1" : "0") + "\n";
    }

    /**
     * UE4 的 {@code UGameUserSettings::FrameRateLimit} 会在引擎启动后覆盖 t.MaxFPS / SetFramePace，
     * 只从 hook 里设 CVar 压不住游戏菜单里的 30fps 上限。这里直接改写 GameUserSettings.ini，
     * 让引擎启动时就读到目标值。
     */
    public void setGameFrameRateLimit(GameServer server, int fps) throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        int value = fps >= 30 && fps <= 360 ? fps : 120;
        String script = "FPS=" + value + "\n" + frameRateLimitScript(server.getConfigDirectory());
        execute(script, null, NORMAL_TIMEOUT_SECONDS, "写入帧率上限");
    }

    /** Persists the startup-only render scale when the user confirms the slider change. */
    public void writeRootRenderScale(GameServer server, String scale) throws OperationException {
        File staging = new File(appContext.getCacheDir(), "root-render-" + UUID.randomUUID());
        if (!staging.mkdir()) throw new OperationException("无法准备渲染精度启动参数");
        File commandLine = new File(staging, COMMAND_LINE_FILE);
        try {
            try (OutputStream output = new FileOutputStream(commandLine)) {
                String content = "../../../Client/Client.uproject -mcsf=" + rootRenderScale(scale) + "\n";
                output.write(content.getBytes(StandardCharsets.UTF_8));
            }
            execute(PresetInstallScript.build(server.getPackageName(), staging.getAbsolutePath(),
                    null, server.getClientDirectory()), null, NORMAL_TIMEOUT_SECONDS,
                    "写入渲染精度启动参数");
        } catch (IOException error) {
            throw new OperationException("无法写入渲染精度启动参数", error);
        } finally {
            commandLine.delete();
            staging.delete();
        }
    }

    private static String rootRenderScale(String scale) {
        if (scale == null || !scale.matches("[0-9]{1,2}(\\.[0-9]{1,2})?")) return "2.0";
        float parsed = Float.parseFloat(scale);
        if (parsed < 0.5f || parsed > 4.0f) return "2.0";
        return String.format(Locale.US, "%.1f", Math.min(4.0f, parsed * 2.0f));
    }

    /**
     * Shared shell body: expects {@code FPS} to hold a validated 30–360 integer, rewrites the
     * FrameRateLimit line, re-aligns ownership/mode with the config directory and verifies it.
     */
    private static String frameRateLimitScript(String configDirectory) {
        String file = configDirectory + "/" + GAME_USER_SETTINGS_FILE;
        return "F=" + q(file) + "\n" +
                "[ -f \"$F\" ] || exit 0\n" +
                "if grep -q '^FrameRateLimit=' \"$F\"; then\n" +
                "  sed -i \"s/^FrameRateLimit=.*/FrameRateLimit=${FPS}.000000/\" \"$F\" || { " +
                "echo WUWA_FPS_WRITE_FAILED >&2; exit 96; }\n" +
                "else\n" +
                "  printf '\\n[/Script/Engine.GameUserSettings]\\nFrameRateLimit=%s.000000\\n' \"$FPS\" " +
                ">> \"$F\" || { echo WUWA_FPS_WRITE_FAILED >&2; exit 96; }\n" +
                "fi\n" +
                "OWNER=$(stat -c '%u:%g' \"$(dirname \"$F\")\" 2>/dev/null || true)\n" +
                "[ -z \"$OWNER\" ] || chown \"$OWNER\" \"$F\" 2>/dev/null || true\n" +
                "chmod 0660 \"$F\" 2>/dev/null || true\n" +
                "grep -q \"^FrameRateLimit=${FPS}.000000$\" \"$F\" || { " +
                "echo WUWA_FPS_VERIFY_FAILED >&2; exit 97; }\n";
    }

    /**
     * Writes the user-tuned CVar list ({@code key=value} per line) read by the native payload at
     * startup. Entries missing from the map keep the payload's built-in default.
     */
    public void writeQualityParameters(GameServer server, Map<String, String> values)
            throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        if (values == null) values = Collections.emptyMap();
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            if (QualityParameter.isExperimentalOverride(key)) continue;
            // Both sides land in a shell heredoc, so only accept the CVar charset.
            if (!key.matches("[A-Za-z0-9._]{3,96}")) continue;
            if (!value.matches("[-0-9.]{1,16}")) continue;
            body.append(key).append('=').append(value).append('\n');
        }
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String heredoc = "cat > \"$DIR/" + HOOK_PARAMS_FILE + "\" <<'WUWA_PARAMS'\n"
                + body + "WUWA_PARAMS\n";
        String script =
                "DIR=" + q(directory) + "\n" +
                "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n" +
                "chmod 0777 \"$DIR\" 2>/dev/null || true\n" +
                heredoc +
                "[ -f \"$DIR/" + HOOK_PARAMS_FILE + "\" ] || { " +
                "echo WUWA_HOOK_WRITE_FAILED >&2; exit 91; }\n" +
                "chmod 0666 \"$DIR/" + HOOK_PARAMS_FILE + "\" 2>/dev/null || true\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS, "写入画质参数");
    }

    /**
     * 用户点“确认修改”后才写这个文件。payload 启动时先看 confirmed=1，才读 params.txt；
     * 这样未确认的改动、清除后残留的旧参数都不会生效。
     */
    public void writeQualityActiveConfig(GameServer server, Map<String, String> values)
            throws OperationException {
        StringBuilder features = new StringBuilder();
        if (values != null) {
            for (String key : values.keySet()) {
                if (key == null || QualityParameter.isExperimentalOverride(key)
                        || !key.matches("[A-Za-z0-9._]{3,96}")) continue;
                if (features.length() > 0) features.append(',');
                features.append(key);
            }
        }
        writeQualityActiveBody(server,
                "confirmed=1\nfeatures=" + features + "\n");
    }

    public void clearQualityActiveConfig(GameServer server) throws OperationException {
        writeQualityActiveBody(server, "confirmed=0\n");
    }

    /** Removes unavailable overrides without changing other parameters or their confirmation. */
    public void removeUnavailableQualityOverrides() throws OperationException {
        StringBuilder script = new StringBuilder("set --");
        for (GameServer server : GameServer.values()) {
            script.append(' ').append(q(server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME));
        }
        script.append('\n').append("""
                [ "$(id -u)" = 0 ] || exit 90
                TEMP=$(mktemp /data/local/tmp/wuwa_params.XXXXXXXX) || exit 90
                trap 'rm -f -- "$TEMP"' EXIT
                KEYS='r[.]Kuro[.]SkeletalMesh[.](EnableKuroDistanceLOD|LODDistanceScale)|r[.]Shadow[.](MaxResolution|MaxCSMResolution|DistanceScale)|foliage[.]DensityScale|__far_render'
                for dir do
                  params="$dir/params.txt"
                  active="$dir/active.conf"
                  if [ -f "$params" ] && [ ! -L "$params" ]; then
                    sed -E '
                      s/^[[:space:]]*('"$KEYS"')[[:space:]]*=.*$//I
                      t remove_npc
                      b
                      :remove_npc
                      d
                    ' "$params" > "$TEMP" || exit 91
                    cmp -s "$TEMP" "$params" || { cat "$TEMP" > "$params" || exit 91; }
                  fi
                  if [ -f "$active" ] && [ ! -L "$active" ]; then
                    sed -E '/^features=/ {
                      :remove_npc
                      s/(^features=|,)('"$KEYS"')(,|$)/\\1/I
                      t remove_npc
                      s/,$//
                    }' "$active" > "$TEMP" || exit 91
                    cmp -s "$TEMP" "$active" || { cat "$TEMP" > "$active" || exit 91; }
                  fi
                done
                """);
        execute(script.toString(), null, NORMAL_TIMEOUT_SECONDS, "清理未开放画质参数");
    }

    /** 控制游戏设置里是否强制显示“插帧/Vulkan”行：enabled=false 时放 ui_spoof_off 文件。 */
    public void setGameUiSpoofEnabled(GameServer server, boolean enabled)
            throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script =
                "DIR=" + q(directory) + "\n" +
                "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n" +
                (enabled
                        ? "rm -f \"$DIR/ui_spoof_off\" 2>/dev/null || true\n" +
                          "touch \"$DIR/ui_spoof\" && chmod 0666 \"$DIR/ui_spoof\"\n"
                        : "rm -f \"$DIR/ui_spoof\" 2>/dev/null || true\n" +
                          "touch \"$DIR/ui_spoof_off\" && chmod 0666 \"$DIR/ui_spoof_off\"\n") +
                "exit 0\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS, "切换游戏设置显示项");
    }

    private void writeQualityActiveBody(GameServer server, String body)
            throws OperationException {
        if (server == null) throw new OperationException("未选择游戏服务器");
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script =
                "DIR=" + q(directory) + "\n" +
                "mkdir -p \"$DIR\" || { echo WUWA_HOOK_DIR_FAILED >&2; exit 90; }\n" +
                "cat > \"$DIR/active.conf\" <<'WUWA_ACTIVE'\n" + body + "WUWA_ACTIVE\n" +
                "chmod 0666 \"$DIR/active.conf\" 2>/dev/null || true\n";
        execute(script, null, NORMAL_TIMEOUT_SECONDS, "写入确认状态");
    }

    /**
     * True when the LSPosed payload has injected into the game at least once and installed all
     * three inline hooks. The payload writes this state file next to its enabled flag.
     */
    public boolean isForceQualityHookActive(GameServer server) throws OperationException {
        if (server == null) return false;
        String directory = server.getFilesDirectory() + "/" + HOOK_DIRECTORY_NAME;
        String script =
                "DIR=" + q(directory) + "\n" +
                "if [ -f \"$DIR/state.txt\" ]; then cat \"$DIR/state.txt\"; fi\n";
        ShellResult result = execute(
                script, null, NORMAL_TIMEOUT_SECONDS, "检测画质增强状态");
        return result.getStdout().contains("hooks_ready=1");
    }

    /**
     * Reads LSPosed's own SQLite config to decide whether this app is enabled as a module and the
     * selected game is inside its scope. Requires Root (the database lives in /data/adb/lspd);
     * returns null when the database cannot be read, so the caller can fall back to the payload
     * state file.
     */
    /**
     * 探测 LSPosed 是否真正接管本模块：优先读 LSPosed 自己的 modules_config.db（启用 + 作用域），
     * 数据库不可读时退回 payload 心跳（state.txt 里的 hooks_ready=1）。
     */
    public LspState probeLspState(GameServer server) {
        if (server == null) return LspState.unknown();
        boolean lspd = false;
        try {
            ShellResult result = execute(
                    "ls -d /data/adb/lspd 2>/dev/null", null, 8, "检测 LSPosed");
            lspd = result.getStdout().contains("/data/adb/lspd");
        } catch (Exception ignored) {
            // No privileged shell yet: fall back to package presence.
        }
        boolean installed = lspd
                || isPackageInstalled("org.lsposed.manager")
                || isPackageInstalled("com.lsposed.manager");

        File copy = new File(appContext.getCacheDir(), "lsposed_modules.db");
        deleteLsposedCopy(copy);
        String destination = copy.getAbsolutePath();
        int uid = android.os.Process.myUid();
        String script =
                "DB=/data/adb/lspd/config/modules_config.db\n" +
                "[ -f \"$DB\" ] || DB=$(find /data/adb/lspd -name 'modules_config.db' " +
                "2>/dev/null | head -n 1)\n" +
                "[ -n \"$DB\" ] || { echo WUWA_LSP_DB_MISSING >&2; exit 93; }\n" +
                "cp -f \"$DB\" " + q(destination) + " 2>/dev/null || { " +
                "echo WUWA_LSP_DB_COPY_FAILED >&2; exit 94; }\n" +
                "if [ -f \"$DB-wal\" ]; then cp -f \"$DB-wal\" " + q(destination + "-wal") +
                " 2>/dev/null; fi\n" +
                // 活库的 -shm 复制过来可能与主库/WAL 不一致，导致 SQLite 回退到旧快照；
                // 只带主库和 WAL，让 SQLite 自己重建 shm 并重放日志。
                "rm -f " + q(destination + "-shm") + " 2>/dev/null\n" +
                "chown " + uid + ":" + uid + " " + q(destination) + " 2>/dev/null\n" +
                "chmod 600 " + q(destination) + " 2>/dev/null\n" +
                "chown " + uid + ":" + uid + " " + q(destination + "-wal") + " 2>/dev/null\n" +
                "chmod 600 " + q(destination + "-wal") + " 2>/dev/null\n";
        boolean dbUnderstood = false;
        boolean enabled = false;
        boolean scoped = false;
        try {
            execute(script, null, NORMAL_TIMEOUT_SECONDS, "读取 LSPosed 模块配置");
            if (copy.isFile() && copy.length() > 0L) {
                LsposedConfigReader.Flags flags = LsposedConfigReader.readFlags(
                        copy, appContext.getPackageName(), server.getPackageName());
                dbUnderstood = flags.understood;
                enabled = flags.enabled;
                scoped = flags.scoped;
            }
        } catch (Exception error) {
            AppLogger.warn("LSP", "读取 LSPosed 配置失败：" + error.getMessage());
        } finally {
            deleteLsposedCopy(copy);
        }

        boolean injected = isHookInjected(server);
        LspState state = dbUnderstood
                ? LspState.fromDatabase(installed, enabled, scoped, injected)
                : LspState.fromHeartbeat(installed, injected);
        AppLogger.warn("LSP", "探测 installed=" + state.installed
                + " db=" + dbUnderstood + " enabled=" + state.enabled
                + " scoped=" + state.scoped + " injected=" + state.injected
                + " active=" + state.active + " reason=" + state.reason);
        return state;
    }

    private boolean isPackageInstalled(String packageName) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                appContext.getPackageManager().getPackageInfo(
                        packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0));
            } else {
                appContext.getPackageManager().getPackageInfo(packageName, 0);
            }
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    /** payload 在游戏进程里写过 hooks_ready=1 即说明注入链路通过。 */
    private boolean isHookInjected(GameServer server) {
        try {
            String statePath = server.getFilesDirectory() + "/"
                    + HOOK_DIRECTORY_NAME + "/" + HOOK_STATE_FILE;
            ShellResult result = execute("cat " + q(statePath) + " 2>/dev/null",
                    null, 8, "检测注入心跳");
            return result.getStdout().contains("hooks_ready=1");
        } catch (Exception error) {
            return false;
        }
    }

    private static void deleteLsposedCopy(File copy) {
        if (copy == null) return;
        //noinspection ResultOfMethodCallIgnored
        copy.delete();
        //noinspection ResultOfMethodCallIgnored
        new File(copy.getAbsolutePath() + "-wal").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(copy.getAbsolutePath() + "-shm").delete();
    }

    /**
     * Restoring the game's original config must also remove the launch file this app injected.
     * Only that single file is deleted; every other file in the Client directory is left alone.
     */
    static String commandLineRemovalScript(GameServer server) {
        String client = server.getClientDirectory();
        return "CLIENT=" + q(client) + "\n" +
                "DEST=\"$CLIENT/" + COMMAND_LINE_FILE + "\"\n" +
                "if [ -e \"$DEST\" ] || [ -L \"$DEST\" ]; then\n" +
                "  chmod 0644 \"$DEST\" 2>/dev/null || true\n" +
                "  rm -f -- \"$DEST\" || { echo WUWA_RESTORE_COMMAND_LINE_DELETE_FAILED >&2; exit 52; }\n" +
                "fi\n" +
                "[ ! -e \"$DEST\" ] || { echo WUWA_RESTORE_COMMAND_LINE_DELETE_FAILED >&2; exit 52; }\n";
    }

    private void replaceFromPrivateDirectoryWithRoot(GameServer server, QualityPreset preset)
            throws OperationException {
        File selectedDirectory = getPresetDirectory(preset);
        String script = PresetInstallScript.build(
                server.getPackageName(), selectedDirectory.getAbsolutePath(),
                server.getConfigDirectory(),
                server.getClientDirectory());
        execute(script, null, NORMAL_TIMEOUT_SECONDS + 4, "替换画质预设");
    }

    private void replaceThroughShizukuStaging(GameServer server, QualityPreset preset)
            throws OperationException {
        String token = UUID.randomUUID().toString().replace("-", "");
        String staging = "/data/local/tmp/wuwa_config_manager_" + token;
        File selectedDirectory = getPresetDirectory(preset);

        try {
            execute(
                    "umask 077; rm -rf -- " + q(staging) + " && mkdir -p " + q(staging),
                    null,
                    NORMAL_TIMEOUT_SECONDS,
                    "准备 Shizuku 临时目录");
            for (String fileName : presetFiles(preset)) {
                stagePrivateFile(new File(selectedDirectory, fileName), staging + "/" + fileName);
            }
            String script = PresetInstallScript.build(
                    server.getPackageName(), staging,
                    server.getConfigDirectory(),
                    server.getClientDirectory());
            execute(script, null, NORMAL_TIMEOUT_SECONDS + 4, "替换画质预设");
        } finally {
            try {
                privilegeManager.execute(
                        "rm -rf -- " + q(staging), null, NORMAL_TIMEOUT_SECONDS);
            } catch (Exception ignored) {
                // The random, private staging directory is best-effort cleanup only.
            }
        }
    }

    private void stagePrivateFile(File source, String destination)
            throws OperationException {
        if (!validPreset(source)) {
            throw new OperationException("预设文件缺失，请重新安装App");
        }
        if (source.length() > MAX_PRESET_BYTES) {
            throw new OperationException(
                    source.getName() + " 超过 8 MB，无法安全传输到 Shizuku");
        }

        byte[] buffer = new byte[BINDER_CHUNK_BYTES];
        boolean first = true;
        try (InputStream input = new FileInputStream(source)) {
            while (true) {
                int count = input.read(buffer);
                if (count < 0) break;
                if (count == 0) continue;
                byte[] chunk = count == buffer.length ? buffer.clone() : Arrays.copyOf(buffer, count);
                String redirect = first ? ">" : ">>";
                execute(
                        "umask 077; cat " + redirect + " " + q(destination),
                        chunk,
                        NORMAL_TIMEOUT_SECONDS,
                        "传输预设文件 " + source.getName());
                first = false;
            }
            if (first) {
                execute(
                        ": > " + q(destination),
                        null,
                        NORMAL_TIMEOUT_SECONDS,
                        "传输预设文件 " + source.getName());
            }
        } catch (IOException error) {
            throw new OperationException("读取私有预设失败：" + source.getName(), error);
        }
    }

    private ShellResult execute(
            String command, byte[] stdin, int timeoutSeconds, String operation)
            throws OperationException {
        long startedAt = android.os.SystemClock.elapsedRealtime();
        AppLogger.debug("Shell", "开始：" + operation + "；timeout=" +
                timeoutSeconds + "s；stdin=" + (stdin == null ? 0 : stdin.length) + "B");
        final ShellResult result;
        try {
            result = privilegeManager.execute(command, stdin, timeoutSeconds);
        } catch (SecurityException error) {
            AppLogger.error("Shell", operation + " 权限失败", error);
            throw new OperationException("权限不足，请检查Shizuku/Root状态", error);
        } catch (Exception error) {
            AppLogger.error("Shell", operation + " 执行异常", error);
            throw new OperationException(operation + "失败：" + safeMessage(error), error);
        }
        if (!result.isSuccess()) {
            AppLogger.error("Shell", operation + " 失败；耗时=" +
                    (android.os.SystemClock.elapsedRealtime() - startedAt) + "ms；exit=" +
                    result.getExitCode() + "；stderr=" + limitLogText(result.getStderr()), null);
            throw new OperationException(describeShellFailure(operation, result));
        }
        AppLogger.debug("Shell", operation + " 成功；耗时=" +
                (android.os.SystemClock.elapsedRealtime() - startedAt) + "ms；exit=" +
                result.getExitCode());
        if (!result.getStderr().trim().isEmpty()) {
            AppLogger.warn("Shell", operation + "；" + limitLogText(result.getStderr()));
        }
        return result;
    }

    private static String limitLogText(String value) {
        if (value == null) return "";
        String normalized = value.replace('\r', ' ').replace('\n', ' ').trim();
        return normalized.length() <= 600 ? normalized : normalized.substring(0, 600) + "…";
    }

    private String describeShellFailure(String operation, ShellResult result) {
        String stderr = result.getStderr().trim();
        if (stderr.contains("WUWA_TARGET_MISSING") || stderr.contains("WUWA_TARGET_EMPTY")) {
            return "未找到游戏配置文件，请确保已安装游戏并至少运行过一次";
        }
        if (stderr.contains("WUWA_FORCE_STOP_FAILED")) {
            return "游戏未能完全退出，操作已停止。请重新检测 Root / Shizuku 权限后重试。" +
                    detail(stderr);
        }
        if (stderr.contains("WUWA_GAME_STILL_RUNNING")) {
            return "游戏仍在运行，为避免覆盖失败已停止操作。请彻底退出游戏后重试。" +
                    detail(stderr);
        }
        if (stderr.contains("WUWA_REPAIR_NOT_EMPTY")) {
            return "重建配置目录失败：清理后仍检测到残留内容。为避免产生半更新配置，请重启手机后重试。" +
                    detail(stderr);
        }
        if (stderr.contains("WUWA_PRESET_ROLLBACK_FAILED")) {
            return "配置操作失败，部分原文件未能恢复。请导出诊断日志查看受影响的文件。"
                    + detail(stderr);
        }
        if (stderr.contains("WUWA_PRESET_BACKUP_FAILED")) {
            return "无法备份原配置，已停止操作。" + detail(stderr);
        }
        if (stderr.contains("WUWA_PRESET_SOURCE_MISSING")) {
            return "安装包中的预设文件缺失。请重新安装画质助手。" + detail(stderr);
        }
        if (stderr.contains("WUWA_PRESET_UNREADABLE")) {
            return "无法确认游戏能读取新文件，已撤销本次变更。"
                    + "当前权限可能受系统限制，可尝试有 Root 权限的设备。" + detail(stderr);
        }
        if (stderr.contains("WUWA_VERIFY_FAILED")) {
            return "写入后的配置与预设不一致，已撤销本次变更。" + detail(stderr);
        }
        if (stderr.contains("WUWA_FPS_WRITE_FAILED") || stderr.contains("WUWA_FPS_VERIFY_FAILED")) {
            return "无法写入或校验游戏帧率上限，请重新检测 Root / Shizuku 权限后重试。";
        }
        if (stderr.contains("WUWA_CLIENT_MISSING")) {
            return "未找到游戏启动目录。请先从桌面打开一次游戏，再回到画质助手重试。";
        }
        if (stderr.contains("WUWA_LAUNCH_UNSAFE_PATH")) {
            return "目标配置文件的类型异常，已停止操作。" + detail(stderr);
        }
        if (stderr.contains("WUWA_LAUNCH_WRITE_FAILED")
                || stderr.contains("WUWA_REPLACE_FAILED")) {
            return "无法写入配置文件。请重新检测权限后重试。" + detail(stderr);
        }
        if (stderr.contains("WUWA_LAUNCH_VERIFY_FAILED")) {
            return "文件未注入，游戏启动失败。请完全退出游戏后重试。";
        }
        if (stderr.contains("WUWA_LAUNCH_READ_ONLY_FAILED")) {
            return "文件未成功注入，游戏启动可能失败。请重新检测权限后重试。";
        }
        if (stderr.contains("WUWA_RESTORE_COMMAND_LINE_DELETE_FAILED")) {
            return "未能清理旧的启动文件，请重新检测 Root / Shizuku 权限后重试。";
        }
        if (stderr.contains("WUWA_HOOK_DIR_FAILED") || stderr.contains("WUWA_HOOK_WRITE_FAILED")) {
            return "无法写入画质增强开关，请重新检测 Root / Shizuku 权限后重试。";
        }
        if (stderr.contains("WUWA_HOOK_VERIFY_FAILED")) {
            return "画质增强开关写入后校验失败，请重试。";
        }
        if (stderr.contains("WUWA_LSP_DB_MISSING") || stderr.contains("WUWA_LSP_DB_COPY_FAILED")) {
            return "无法读取 LSPosed 配置，请在 LSPosed 中确认本模块已启用并勾选《鸣潮》作用域。";
        }
        String lowerError = stderr.toLowerCase(Locale.ROOT);
        if (lowerError.contains("transport endpoint is not connected")) {
            return "系统共享存储连接已中断，当前无法访问游戏配置目录。\n\n" +
                    "请依次尝试：\n" +
                    "1. 打开 Shizuku，确认服务仍在运行；\n" +
                    "2. 回到本 App 点击状态卡重新检测；\n" +
                    "3. 若仍失败，请重启 Shizuku 或手机后重试。\n\n" +
                    "本次操作没有完成，请不要将其视为成功。" + detail(stderr);
        }
        if (lowerError.contains("permission denied")) {
            return "权限不足，请检查Shizuku/Root状态" + detail(stderr);
        }
        String message = operation + "失败（退出码 " + result.getExitCode() + "）";
        return message + detail(stderr.isEmpty() ? result.getStdout().trim() : stderr);
    }

    private void requirePresets(QualityPreset preset) throws OperationException {
        if (!presetsReady(preset)) {
            throw new OperationException("预设文件缺失，请重新安装App");
        }
    }

    private void copyEncryptedAssetAtomically(String assetPath, File destination)
            throws IOException {
        File temporary = new File(destination.getParentFile(), destination.getName() + ".tmp");
        if (temporary.exists() && !temporary.delete()) {
            throw new IOException("无法清理临时预设文件");
        }
        byte[] plaintext = EncryptedConfigAssets.read(appContext, assetPath);
        try (OutputStream output = new FileOutputStream(temporary, false)) {
            output.write(plaintext);
            output.flush();
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
        if (!temporary.isFile()) {
            temporary.delete();
            throw new IOException("预设文件复制失败：" + assetPath);
        }
        if (destination.exists() && !destination.delete()) {
            temporary.delete();
            throw new IOException("无法更新工作预设：" + assetPath);
        }
        if (!temporary.renameTo(destination)) {
            temporary.delete();
            throw new IOException("无法写入工作预设：" + assetPath);
        }
    }

    private void invalidateWorkingPresets() {
        for (QualityPreset preset : QualityPreset.availableValues()) {
            File directory = getPresetDirectory(preset);
            for (String fileName : ALL_PRESET_FILES) {
                new File(directory, fileName).delete();
                new File(directory, fileName + ".tmp").delete();
            }
            new File(directory, LEGACY_DEVICE_PROFILE_FILE).delete();
            new File(directory, LEGACY_DEVICE_PROFILE_FILE + ".tmp").delete();
        }
        // Clean up the previous single-tier working layout during app upgrades.
        new File(presetDirectory, ENGINE_FILE).delete();
        new File(presetDirectory, DEVICE_PROFILE_FILE).delete();
        new File(presetDirectory, LEGACY_DEVICE_PROFILE_FILE).delete();
    }

    private static boolean validPreset(File file) {
        return file.isFile();
    }

    private static boolean usablePreset(File file) {
        if (!validPreset(file)) return false;
        if (file.length() == 0L) return true;
        byte[] buffer = new byte[512];
        try (InputStream input = new FileInputStream(file)) {
            int count = input.read(buffer);
            if (count <= 0) return false;
            String header = new String(buffer, 0, count, java.nio.charset.StandardCharsets.UTF_8);
            return !header.contains(PRESET_PLACEHOLDER_MARKER);
        } catch (IOException error) {
            return false;
        }
    }

    private boolean allPresetsReady() {
        for (QualityPreset preset : QualityPreset.availableValues()) {
            if (!presetsReady(preset)) return false;
        }
        return true;
    }

    /** Working copy of one decrypted preset file, for flows that need to reuse its content. */
    public File getWorkingPresetFile(QualityPreset preset, String fileName) {
        return new File(getPresetDirectory(preset), fileName);
    }

    private File getPresetDirectory(QualityPreset preset) {
        return new File(presetDirectory, preset.getId());
    }

    private static String q(String value) {
        return ShellEscaper.quote(value);
    }

    private static String detail(String shellDetail) {
        String cleaned = shellDetail
                .replaceAll("WUWA_[A-Z_]+", "")
                .trim();
        return cleaned.isEmpty() ? "" : "\n\n详细信息：" + cleaned;
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }
}

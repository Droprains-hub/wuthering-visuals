package com.wuwa.config.manager.ui.controller;

import android.content.SharedPreferences;
import android.os.Handler;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.data.ConfigRepository;
import com.wuwa.config.manager.data.OperationException;
import com.wuwa.config.manager.diagnostics.AppLogger;
import com.wuwa.config.manager.model.CharacterNames;
import com.wuwa.config.manager.model.GameServer;
import com.wuwa.config.manager.ui.CapsuleChoiceGroup;
import com.wuwa.config.manager.ui.NeonSwitchView;

import java.util.concurrent.ExecutorService;

/**
 * Root 方案的总开关与原生帧率设置。
 *
 * <p>画质档位已被参数页取代：这里只维护 {@code enabled} 开关、{@code native120} 开关和
 * {@code targetfps} 目标帧率，注入状态由主页/配置页的 LSPosed 横幅统一展示。</p>
 */
public final class ForceQualityController {
    public interface Host {
        GameServer selectedServer();
        boolean isInstalled(GameServer server);
        void showError(String message);
        /** 开关状态变化（用于重新检测 LSPosed 与刷新参数可编辑性）。 */
        void onEnabledChanged(boolean enabled);
    }

    private static final String KEY_ENABLED = "force_quality_hook_enabled";

    /** 供页面判断参数是否可编辑（未启用时一律置灰）。 */
    public static boolean isEnabled(SharedPreferences preferences) {
        return preferences != null && preferences.getBoolean(KEY_ENABLED, false);
    }
    private static final String KEY_NATIVE_120 = "force_quality_native_120";
    private static final String KEY_ANTI_FADE = "anti_fade_current";
    private static final String KEY_ANTI_FADE_GLOBAL = "anti_fade_global";
    private static final String KEY_ANTI_FADE_CHAR = "anti_fade_char";
    private static final String KEY_FPS_TARGET = "force_quality_target_fps";
    private static final int DEFAULT_FPS = 120;

    private final AppCompatActivity activity;
    private final ConfigRepository repository;
    private final ExecutorService worker;
    private final Handler mainHandler;
    private final SharedPreferences preferences;
    private final Host host;

    private NeonSwitchView toggle;
    private NeonSwitchView native120Switch;
    private NeonSwitchView antiFadeSwitch;
    private NeonSwitchView antiFadeGlobalSwitch;
    private CapsuleChoiceGroup fpsGroup;
    private MaterialButton fpsCustomButton;
    private int targetFps = DEFAULT_FPS;
    private boolean binding;
    private boolean destroyed;
    private volatile String lastSyncedSignature;
    private boolean controlsEnabled;

    public ForceQualityController(
            AppCompatActivity activity,
            ConfigRepository repository,
            ExecutorService worker,
            Handler mainHandler,
            SharedPreferences preferences,
            Host host) {
        this.activity = activity;
        this.repository = repository;
        this.worker = worker;
        this.mainHandler = mainHandler;
        this.preferences = preferences;
        this.host = host;
    }

    public void bind(
            NeonSwitchView toggle,
            NeonSwitchView native120Switch,
            NeonSwitchView antiFadeSwitch,
            NeonSwitchView antiFadeGlobalSwitch,
            CapsuleChoiceGroup fpsGroup) {
        this.toggle = toggle;
        this.native120Switch = native120Switch;
        this.antiFadeSwitch = antiFadeSwitch;
        this.antiFadeGlobalSwitch = antiFadeGlobalSwitch;
        this.fpsGroup = fpsGroup;
        this.fpsCustomButton = fpsGroup == null
                ? null : fpsGroup.findViewById(R.id.force_quality_fps_custom);
        if (toggle == null) return;

        binding = true;
        toggle.setChecked(preferences.getBoolean(KEY_ENABLED, false));
        if (native120Switch != null) {
            native120Switch.setChecked(preferences.getBoolean(KEY_NATIVE_120, false));
        }
        if (antiFadeSwitch != null) {
            antiFadeSwitch.setChecked(preferences.getBoolean(KEY_ANTI_FADE, false));
        }
        if (antiFadeGlobalSwitch != null) {
            antiFadeGlobalSwitch.setChecked(preferences.getBoolean(KEY_ANTI_FADE_GLOBAL, false));
        }
        targetFps = normalizeFps(preferences.getInt(KEY_FPS_TARGET, DEFAULT_FPS));
        bindFpsSelection();
        updateFpsVisibility();
        binding = false;

        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            if (!controlsEnabled) {
                toggleChecked(!checked);
                return;
            }
            onToggled(checked);
        });
        if (native120Switch != null) {
            native120Switch.setOnCheckedChangeListener((button, checked) -> {
                if (binding) return;
                if (!controlsEnabled) {
                    setNative120Checked(!checked);
                    return;
                }
                onNative120Toggled(checked);
            });
        }
        if (antiFadeSwitch != null) {
            antiFadeSwitch.setOnCheckedChangeListener((button, checked) -> {
                if (binding) return;
                if (!controlsEnabled) {
                    setSwitchChecked(antiFadeSwitch, !checked);
                    return;
                }
                onAntiFadeToggled(KEY_ANTI_FADE, antiFadeSwitch, checked);
                if (checked) showCharacterPicker();
            });
        }
        if (antiFadeGlobalSwitch != null) {
            antiFadeGlobalSwitch.setOnCheckedChangeListener((button, checked) -> {
                if (binding) return;
                if (!controlsEnabled) {
                    setSwitchChecked(antiFadeGlobalSwitch, !checked);
                    return;
                }
                onAntiFadeToggled(KEY_ANTI_FADE_GLOBAL, antiFadeGlobalSwitch, checked);
            });
        }
        if (fpsGroup != null) {
            fpsGroup.addOnCapsuleCheckedListener((group, checkedId, isChecked) -> {
                if (binding || !isChecked) return;
                if (!controlsEnabled) {
                    restoreFpsSelection();
                    return;
                }
                onFpsOptionSelected(checkedId);
            });
        }
    }

    /** The FPS feature and the graphics override can be enabled independently. */
    public void setInteractionEnabled(boolean rootModuleReady) {
        GameServer server = host.selectedServer();
        boolean enabled = rootModuleReady && server != null && host.isInstalled(server);
        boolean justEnabled = !controlsEnabled && enabled;
        controlsEnabled = enabled;
        applyAlpha(toggle, enabled);
        applyAlpha(native120Switch, enabled);
        applyAlpha(antiFadeSwitch, enabled);
        applyAlpha(antiFadeGlobalSwitch, enabled);
        if (fpsGroup != null) {
            fpsGroup.setEnabled(enabled);
            for (int index = 0; index < fpsGroup.getChildCount(); index++) {
                applyAlpha(fpsGroup.getChildAt(index), enabled);
            }
        }
        if (justEnabled) refresh();
    }

    public void refresh() {
        ensureEnabledFile();
    }

    /** “清除修改”后复位开关与偏好，避免 App 再启动时把文件写回去。 */
    public void resetAfterClear() {
        preferences.edit()
                .putBoolean(KEY_ENABLED, false)
                .putBoolean(KEY_NATIVE_120, false)
                .putBoolean(KEY_ANTI_FADE, false)
                .putBoolean(KEY_ANTI_FADE_GLOBAL, false)
                .remove(KEY_ANTI_FADE_CHAR)
                .putInt(KEY_FPS_TARGET, DEFAULT_FPS)
                .remove("force_quality_hook_mode")
                .apply();
        binding = true;
        if (toggle != null) toggle.setChecked(false);
        if (native120Switch != null) native120Switch.setChecked(false);
        if (antiFadeSwitch != null) antiFadeSwitch.setChecked(false);
        if (antiFadeGlobalSwitch != null) antiFadeGlobalSwitch.setChecked(false);
        targetFps = DEFAULT_FPS;
        bindFpsSelection();
        updateFpsVisibility();
        binding = false;
        lastSyncedSignature = null;
    }

    public void destroy() {
        destroyed = true;
        if (toggle != null) toggle.setOnCheckedChangeListener(null);
        if (native120Switch != null) native120Switch.setOnCheckedChangeListener(null);
        if (antiFadeSwitch != null) antiFadeSwitch.setOnCheckedChangeListener(null);
        if (antiFadeGlobalSwitch != null) antiFadeGlobalSwitch.setOnCheckedChangeListener(null);
        if (fpsGroup != null) fpsGroup.clearOnCapsuleCheckedListeners();
    }

    private void applyAlpha(View view, boolean enabled) {
        if (view == null) return;
        view.setAlpha(enabled ? 1f : 0.45f);
        view.setEnabled(enabled);
    }

    /**
     * 让注入目录里的 enabled 文件与开关保持一致。
     * 之前只有「用户点开关」时才写文件，App 重装/文件被外部改掉后会出现
     * 「界面显示已启用、实际文件是 0」或反过来的错位，这里在启动和刷新时自愈。
     */
    private void ensureEnabledFile() {
        if (destroyed || toggle == null || !controlsEnabled) return;
        final boolean desired = toggle.isChecked();
        final boolean native120 = native120Enabled();
        final boolean antiFade = antiFadeEnabled(antiFadeSwitch, KEY_ANTI_FADE);
        final boolean antiFadeGlobal = antiFadeEnabled(antiFadeGlobalSwitch, KEY_ANTI_FADE_GLOBAL);
        final String antiFadeChar = preferences.getString(KEY_ANTI_FADE_CHAR, "");
        if (!desired && !native120 && !antiFade && !antiFadeGlobal) return;
        final int fps = normalizeFps(targetFps);
        String mode = preferences.getString("force_quality_hook_mode",
                ConfigRepository.HOOK_MODE_EXTREME);
        if (!ConfigRepository.HOOK_MODE_LIMIT.equals(mode)) {
            mode = ConfigRepository.HOOK_MODE_EXTREME;
        }
        final String modeValue = mode;
        // 四个文件一起同步：只补 enabled 不够。重装/清游戏数据后 mode、native120、
        // targetfps 会丢失，payload 会退回 extreme/120，表现就是「界面开了但画质不对」。
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) return;
        final String signature = server.getPackageName() + "|" + desired + "|"
                + modeValue + "|" + native120 + "|" + fps + "|" + antiFade + "|" + antiFadeGlobal
                + "|" + antiFadeChar;
        if (signature.equals(lastSyncedSignature)) return;
        worker.execute(() -> {
            try {
                repository.setForceQualityHookEnabled(server, desired);
                repository.setForceQualityHookMode(server, modeValue);
                syncFrameRate(server, native120, fps);
                repository.setAntiFade(server, antiFade, antiFadeGlobal);
                repository.setAntiFadeCharacter(server, antiFadeChar);
                lastSyncedSignature = signature;
                AppLogger.info("ForceQuality", "hook 文件已同步=" + signature);
            } catch (Exception error) {
                AppLogger.warn("ForceQuality", "同步 hook 文件失败：" + safeMessage(error));
            }
        });
    }

    private void syncFrameRate(GameServer server, boolean enabled, int fps)
            throws OperationException {
        repository.setForceQualityFrameRate(server, enabled, fps);
        if (!enabled) return;
        try {
            repository.setGameFrameRateLimit(server, fps);
        } catch (OperationException error) {
            AppLogger.warn("ForceQuality", "帧率开关已保存，游戏设置同步失败：" + safeMessage(error));
        }
    }

    private void onToggled(boolean checked) {
        if (destroyed) return;
        preferences.edit().putBoolean(KEY_ENABLED, checked).apply();
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) {
            if (checked) {
                toggleChecked(false);
                preferences.edit().putBoolean(KEY_ENABLED, false).apply();
                host.showError(activity.getString(R.string.launch_game_not_installed));
            }
            return;
        }
        if (!checked) {
            lastSyncedSignature = null;
            writeEnabled(server, false);
            host.onEnabledChanged(false);
            return;
        }
        worker.execute(() -> {
            try {
                repository.setForceQualityHookEnabled(server, true);
                // 参数化后档位文件只作为 payload 的兜底，固定写 extreme。
                repository.setForceQualityHookMode(server, ConfigRepository.HOOK_MODE_EXTREME);
                mainHandler.post(() -> host.onEnabledChanged(true));
            } catch (Exception error) {
                AppLogger.error("ForceQuality", "写入画质增强开关失败", error);
                final String message = safeMessage(error);
                mainHandler.post(() -> {
                    if (destroyed) return;
                    toggleChecked(false);
                    preferences.edit().putBoolean(KEY_ENABLED, false).apply();
                    host.showError(message);
                });
            }
        });
    }

    private void onNative120Toggled(boolean enabled) {
        if (destroyed) return;
        preferences.edit().putBoolean(KEY_NATIVE_120, enabled).apply();
        updateFpsVisibility();
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) return;
        int fps = targetFps;
        lastSyncedSignature = null;
        worker.execute(() -> {
            try {
                syncFrameRate(server, enabled, fps);
            } catch (Exception error) {
                AppLogger.error("ForceQuality", "写入帧率上限开关失败", error);
                final String message = safeMessage(error);
                mainHandler.post(() -> {
                    if (destroyed || host.selectedServer() != server
                            || native120Enabled() != enabled) return;
                    setNative120Checked(!enabled);
                    preferences.edit().putBoolean(KEY_NATIVE_120, !enabled).apply();
                    updateFpsVisibility();
                    host.showError(message);
                });
            }
        });
    }

    private void onFpsOptionSelected(int checkedId) {
        if (destroyed || fpsGroup == null) return;
        if (checkedId == R.id.force_quality_fps_custom) {
            showCustomFpsDialog();
            return;
        }
        int value = checkedId == R.id.force_quality_fps_90 ? 90
                : checkedId == R.id.force_quality_fps_144 ? 144
                : checkedId == R.id.force_quality_fps_165 ? 165 : 120;
        applyTargetFps(value, false);
    }

    private void showCustomFpsDialog() {
        final EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(targetFps));
        input.setSelectAllOnFocus(true);
        int padding = (int) (activity.getResources().getDisplayMetrics().density * 20);
        input.setPadding(padding, padding / 2, padding, padding / 2);
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.fps_custom_title)
                .setMessage(R.string.fps_custom_message)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> restoreFpsSelection())
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    int value;
                    try {
                        value = Integer.parseInt(input.getText().toString().trim());
                    } catch (NumberFormatException error) {
                        restoreFpsSelection();
                        return;
                    }
                    if (value < 30 || value > 360) {
                        Toast.makeText(activity, R.string.fps_custom_message,
                                Toast.LENGTH_SHORT).show();
                        restoreFpsSelection();
                        return;
                    }
                    applyTargetFps(value, true);
                })
                .setOnCancelListener(dialog -> restoreFpsSelection())
                .show();
    }

    private void applyTargetFps(int value, boolean custom) {
        int previous = targetFps;
        targetFps = value;
        preferences.edit().putInt(KEY_FPS_TARGET, value).apply();
        if (fpsCustomButton != null) {
            fpsCustomButton.setText(custom
                    ? activity.getString(R.string.fps_option_custom) + "(" + value + ")"
                    : activity.getString(R.string.fps_option_custom));
        }
        binding = true;
        if (fpsGroup != null) fpsGroup.check(custom
                ? R.id.force_quality_fps_custom : fpsButtonIdFor(value));
        binding = false;
        GameServer server = host.selectedServer();
        if (server != null && host.isInstalled(server)) {
            boolean enabled = native120Enabled();
            lastSyncedSignature = null;
            worker.execute(() -> {
                try {
                    syncFrameRate(server, enabled, value);
                } catch (Exception error) {
                    AppLogger.warn("ForceQuality", "写入目标帧率失败：" + safeMessage(error));
                    mainHandler.post(() -> {
                        if (destroyed || host.selectedServer() != server || targetFps != value) return;
                        targetFps = previous;
                        preferences.edit().putInt(KEY_FPS_TARGET, previous).apply();
                        restoreFpsSelection();
                        host.showError(safeMessage(error));
                    });
                }
            });
        }
    }

    private void restoreFpsSelection() {
        binding = true;
        bindFpsSelection();
        binding = false;
    }

    private void bindFpsSelection() {
        if (fpsGroup == null) return;
        int selectedId = fpsButtonIdFor(targetFps);
        if (selectedId == 0) {
            fpsGroup.check(R.id.force_quality_fps_custom);
            if (fpsCustomButton != null) {
                fpsCustomButton.setText(activity.getString(R.string.fps_option_custom)
                        + "(" + targetFps + ")");
            }
        } else {
            fpsGroup.check(selectedId);
            if (fpsCustomButton != null) {
                fpsCustomButton.setText(R.string.fps_option_custom);
            }
        }
    }

    private int fpsButtonIdFor(int value) {
        switch (value) {
            case 90: return R.id.force_quality_fps_90;
            case 120: return R.id.force_quality_fps_120;
            case 144: return R.id.force_quality_fps_144;
            case 165: return R.id.force_quality_fps_165;
            default: return 0;
        }
    }

    private void updateFpsVisibility() {
        boolean visible = native120Switch != null && native120Switch.isChecked();
        if (fpsGroup != null) fpsGroup.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void writeEnabled(GameServer server, boolean enabled) {
        worker.execute(() -> {
            try {
                repository.setForceQualityHookEnabled(server, enabled);
            } catch (Exception error) {
                AppLogger.warn("ForceQuality", "写入画质增强开关失败：" + safeMessage(error));
            }
        });
    }

    private void toggleChecked(boolean checked) {
        if (toggle == null) return;
        binding = true;
        toggle.setChecked(checked);
        binding = false;
    }

    private void setNative120Checked(boolean checked) {
        if (native120Switch == null) return;
        binding = true;
        native120Switch.setChecked(checked);
        binding = false;
    }

    /** 打开「当前角色」时让用户确认绑定：跟随当前角色，或固定到检测到的这个角色。 */
    private void showCharacterPicker() {
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) return;
        worker.execute(() -> {
            String detected = "";
            java.util.List<String> known = new java.util.ArrayList<>();
            try {
                detected = repository.readCurrentCharacter(server);
                for (String line : repository.readCharacterList(server).split("\\r?\\n")) {
                    String value = line.trim();
                    if (!value.isEmpty() && !known.contains(value)) known.add(value);
                }
            } catch (OperationException ignored) {
                // 游戏未运行或文件尚未生成时只提供「跟随当前角色」。
            }
            final String className = detected;
            final java.util.List<String> learned = known;
            mainHandler.post(() -> presentCharacterPicker(className, learned));
        });
    }

    private void presentCharacterPicker(String className, java.util.List<String> learned) {
        if (destroyed) return;
        final String follow = "";
        final String selected = preferences.getString(KEY_ANTI_FADE_CHAR, "");
        final java.util.List<String> labels = new java.util.ArrayList<>();
        final java.util.List<String> values = new java.util.ArrayList<>();
        labels.add(follow.equals(selected)
                ? activity.getString(R.string.anti_fade_follow_current) + "（当前）"
                : activity.getString(R.string.anti_fade_follow_current));
        values.add(follow);
        java.util.List<String> ordered = new java.util.ArrayList<>();
        if (!className.isEmpty()) ordered.add(className);
        for (String item : learned) {
            if (!item.equals(className)) ordered.add(item);
        }
        for (String item : ordered) {
            String label = CharacterNames.display(item) + "（" + item + "）";
            labels.add(item.equals(selected) ? label + "（当前）" : label);
            values.add(item);
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.anti_fade_char_title)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (which < 0 || which >= values.size()) return;
                    preferences.edit().putString(KEY_ANTI_FADE_CHAR, values.get(which)).apply();
                    lastSyncedSignature = null;
                    ensureEnabledFile();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void onAntiFadeToggled(String key, NeonSwitchView view, boolean checked) {
        if (destroyed) return;
        preferences.edit().putBoolean(key, checked).apply();
        lastSyncedSignature = null;
        ensureEnabledFile();
    }

    private boolean antiFadeEnabled(NeonSwitchView view, String key) {
        return view != null ? view.isChecked() : preferences.getBoolean(key, false);
    }

    private void setSwitchChecked(NeonSwitchView view, boolean checked) {
        if (view == null) return;
        binding = true;
        view.setChecked(checked);
        binding = false;
    }

    private boolean native120Enabled() {
        return native120Switch != null
                ? native120Switch.isChecked() : preferences.getBoolean(KEY_NATIVE_120, false);
    }

    private static int normalizeFps(int fps) {
        return fps >= 30 && fps <= 360 ? fps : DEFAULT_FPS;
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }
}

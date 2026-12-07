package com.wuwa.config.manager.ui.controller;

import android.os.Handler;

import com.wuwa.config.manager.R;
import com.wuwa.config.manager.data.ConfigRepository;
import com.wuwa.config.manager.diagnostics.AppLogger;
import com.wuwa.config.manager.model.GameServer;
import com.wuwa.config.manager.model.QualityPreset;

import java.util.concurrent.ExecutorService;

/** Owns configuration replacement and the launch-game flow. */
public final class ConfigurationOperationsController {
    public interface Host {
        GameServer selectedServer();
        QualityPreset selectedPreset();
        boolean isInstalled(GameServer server);
        boolean validateOperation(GameServer server, boolean needsPreset);
        String serverDisplayName(GameServer server);
        String presetDisplayName(QualityPreset preset);
        String string(int resourceId);
        String string(int resourceId, Object... arguments);
        void showConfirmation(
                String title, String message, int positiveButtonText, Runnable positiveAction);
        void beginOperation(String progressMessage);
        void finishOperation();
        void showOperationSuccess();
        void showSuccess(String title, String message);
        /** 清除修改后同步复位 App 内的开关/参数，避免下次打开又写回游戏。 */
        void onModificationsCleared();
        void showError(String message);
        void startGame(GameServer server);
    }

    private final ConfigRepository repository;
    private final ExecutorService worker;
    private final Handler mainHandler;
    private final Host host;
    private boolean destroyed;

    public ConfigurationOperationsController(
            ConfigRepository repository,
            ExecutorService worker,
            Handler mainHandler,
            Host host) {
        this.repository = repository;
        this.worker = worker;
        this.mainHandler = mainHandler;
        this.host = host;
    }

    /** 免Root scheme: swaps the built-in preset files with the selected tier. */
    public void replaceSelectedPreset() {
        GameServer server = host.selectedServer();
        if (!host.validateOperation(server, true)) return;
        QualityPreset preset = host.selectedPreset();
        if (repository.hasEmptyPresetFile(preset)) {
            host.showConfirmation(
                    host.string(R.string.preset_empty_warning_title),
                    host.string(
                            R.string.preset_empty_warning_message,
                            host.presetDisplayName(preset)),
                    R.string.continue_test,
                    () -> replace(server, preset));
            return;
        }
        replace(server, preset);
    }

    /** Launches the selected game after any queued configuration writes have finished. */
    public void launchGame(boolean installPresetLaunchFile) {
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) {
            host.showError(host.string(R.string.launch_game_not_installed));
            return;
        }
        if (installPresetLaunchFile && !host.validateOperation(server, true)) return;
        QualityPreset preset = installPresetLaunchFile ? host.selectedPreset() : null;
        AppLogger.info("Launch", "打开游戏；服务器=" + server.getPackageName()
                + "；写入免 Root 启动文件=" + installPresetLaunchFile);
        host.beginOperation(host.string(R.string.launch_game_progress));
        worker.execute(() -> {
            try {
                if (installPresetLaunchFile) repository.prepareLaunchCommandLine(server, preset);
                mainHandler.post(() -> {
                    if (destroyed) return;
                    host.finishOperation();
                    host.startGame(server);
                });
            } catch (Exception error) {
                mainHandler.post(() -> {
                    if (destroyed) return;
                    host.finishOperation();
                    host.showError(safeMessage(error));
                });
            }
        });
    }

    /** 清除本软件写入的所有修改（配置文件 + 启动参数 + Root 注入目录），执行前必须二次确认。 */
    public void clearModifications() {
        GameServer server = host.selectedServer();
        if (!host.validateOperation(server, false)) return;
        host.showConfirmation(
                host.string(R.string.clear_modifications_title),
                host.string(R.string.clear_modifications_message),
                R.string.clear_modifications_confirm,
                () -> runClearModifications(server));
    }

    private void runClearModifications(GameServer server) {
        host.beginOperation(host.string(R.string.clear_modifications_progress));
        worker.execute(() -> {
            try {
                repository.clearModifications(server);
                mainHandler.post(() -> {
                    host.onModificationsCleared();
                    host.finishOperation();
                    host.showSuccess(
                            host.string(R.string.clear_modifications_title),
                            host.string(R.string.clear_modifications_done));
                });
            } catch (Exception error) {
                AppLogger.error("ClearMods", "清除修改失败", error);
                mainHandler.post(() -> {
                    host.finishOperation();
                    host.showError(safeMessage(error));
                });
            }
        });
    }

    public void destroy() {
        destroyed = true;
    }

    private void replace(GameServer server, QualityPreset preset) {
        AppLogger.info("Replace", "请求替换画质；服务器=" + server.getPackageName()
                + "；预设=" + preset.name());
        runOperation(
                host.string(R.string.progress_replace, host.presetDisplayName(preset)),
                () -> repository.replace(server, preset));
    }

    private void runOperation(String progressMessage, ThrowingAction action) {
        host.beginOperation(progressMessage);
        worker.execute(() -> {
            try {
                action.run();
                mainHandler.post(() -> {
                    if (destroyed) return;
                    host.finishOperation();
                    host.showOperationSuccess();
                });
            } catch (Exception error) {
                mainHandler.post(() -> {
                    if (destroyed) return;
                    host.finishOperation();
                    host.showError(safeMessage(error));
                });
            }
        });
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private interface ThrowingAction {
        void run() throws Exception;
    }
}

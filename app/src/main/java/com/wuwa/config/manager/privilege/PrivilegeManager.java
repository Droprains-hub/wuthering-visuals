package com.wuwa.config.manager.privilege;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.wuwa.config.manager.BuildConfig;
import com.wuwa.config.manager.diagnostics.AppLogger;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import rikka.shizuku.Shizuku;

public final class PrivilegeManager implements AutoCloseable {
    public interface Listener {
        void onPrivilegeStateChanged(PrivilegeState state);
    }

    private static final int SHIZUKU_PERMISSION_REQUEST = 6102;
    private static final int ROOT_CHECK_TIMEOUT_SECONDS = 12;
    /**
     * Root managers place `su` in different places and not every ROM exposes it through the app
     * process PATH. Probed in order; the first binary that exists answers for all of them.
     */
    private static final String[] ROOT_SU_CANDIDATES = {
            "su", "/system/bin/su", "/system/xbin/su", "/debug_ramdisk/su", "/sbin/su"
    };
    private static final long SHIZUKU_BIND_TIMEOUT_MILLIS = 8_000L;
    private static final int SHIZUKU_HEALTH_TIMEOUT_SECONDS = 4;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService rootChecker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "wuwa-root-check");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService shizukuProbeWorker =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "wuwa-shizuku-probe");
                thread.setDaemon(true);
                return thread;
            });
    private final AtomicInteger refreshGeneration = new AtomicInteger();
    private final AtomicBoolean bindingShizuku = new AtomicBoolean();
    private final AtomicBoolean fallbackProbeRunning = new AtomicBoolean();
    private final Object shizukuProcessLock = new Object();

    private volatile boolean checkingRoot = true;
    /** Effective Root capability: a working `su`, or a Shizuku service running as uid 0. */
    private volatile boolean rootAvailable;
    /** `su -c id -u` answered 0 for this app's own process. */
    private volatile boolean directRoot;
    /** The Shizuku user-service process itself runs as uid 0 (Shizuku started with Root). */
    private volatile boolean rootViaShizuku;
    /** Transcript of the last Root probe; exported with the diagnostics bundle. */
    private volatile String rootProbeReport = "未检测";
    private volatile PrivilegeState.ShizukuStatus shizukuStatus =
            PrivilegeState.ShizukuStatus.NOT_RUNNING;
    private volatile String detail;
    private volatile IShellService shizukuService;
    private volatile boolean permissionRequested;
    private volatile boolean closed;
    private volatile CountDownLatch serviceConnectionLatch;
    private volatile boolean rebuildingShizuku;
    private volatile boolean verifiedShizukuService;
    private volatile boolean shizukuProcessFallback;
    private volatile Method shizukuNewProcessMethod;
    private final AtomicInteger bindGeneration = new AtomicInteger();
    private Listener listener;

    private final Shizuku.OnBinderReceivedListener binderReceivedListener =
            this::onShizukuBinderReceived;
    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        bindGeneration.incrementAndGet();
        bindingShizuku.set(false);
        fallbackProbeRunning.set(false);
        shizukuService = null;
        verifiedShizukuService = false;
        shizukuProcessFallback = false;
        shizukuStatus = PrivilegeState.ShizukuStatus.NOT_RUNNING;
        permissionRequested = false;
        rootViaShizuku = false;
        refreshRootAvailability();
        detail = "Shizuku 服务已停止。请先在 Shizuku 中重新启动服务，再点击重新连接。";
        notifyState();
    };
    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
            (requestCode, grantResult) -> {
                if (requestCode != SHIZUKU_PERMISSION_REQUEST) return;
                permissionRequested = false;
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindShizukuService();
                } else {
                    shizukuStatus = PrivilegeState.ShizukuStatus.DENIED;
                    detail = "Shizuku 授权被拒绝";
                    notifyState();
                }
            };
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            int generation = bindGeneration.incrementAndGet();
            bindingShizuku.set(false);
            IShellService service = IShellService.Stub.asInterface(binder);
            if (service == null || !binder.pingBinder()) {
                shizukuService = null;
                verifiedShizukuService = false;
                shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
                detail = "Shizuku Shell 服务连接无效";
                finishConnectionWait();
                activateShizukuProcessFallback(generation, detail);
            } else {
                shizukuService = service;
                verifiedShizukuService = false;
                shizukuProcessFallback = false;
                shizukuStatus = PrivilegeState.ShizukuStatus.CONNECTING;
                detail = "正在验证 Shizuku Shell 服务";
                verifyShizukuServiceAsync(service, generation);
            }
            rebuildingShizuku = false;
            notifyState();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bindGeneration.incrementAndGet();
            bindingShizuku.set(false);
            shizukuService = null;
            verifiedShizukuService = false;
            if (rebuildingShizuku) return;
            if (shizukuProcessFallback && isShizukuBinderAuthorized()) {
                shizukuStatus = PrivilegeState.ShizukuStatus.READY;
                detail = "Shizuku 已连接（兼容模式）";
                notifyState();
                return;
            }
            shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
            detail = "Shizuku Shell 服务已断开。请点击重新连接后再执行文件操作。";
            CountDownLatch latch = serviceConnectionLatch;
            if (latch != null) latch.countDown();
            notifyState();
        }
    };

    private final Shizuku.UserServiceArgs userServiceArgs;
    private final boolean removeUserServiceOnClose;

    public PrivilegeManager(Context context) {
        this(context, true);
    }

    public PrivilegeManager(Context context, boolean removeUserServiceOnClose) {
        appContext = context.getApplicationContext();
        this.removeUserServiceOnClose = removeUserServiceOnClose;
        userServiceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(appContext.getPackageName(), ShellUserService.class.getName()))
                .tag("wuwa_config_shell")
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionResultListener);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
        notifyState();
    }

    public PrivilegeState getState() {
        return new PrivilegeState(checkingRoot, rootAvailable, shizukuStatus, detail);
    }

    /** Probes the current state without opening a system authorization prompt. */
    public void refresh() {
        refresh(false);
    }

    /**
     * Probes Root first and, when Root is unavailable, requests Shizuku authorization.
     * Call this only after a user action that clearly needs privileged file access.
     */
    public void requestAuthorization() {
        refresh(true);
    }

    private void refresh(boolean requestShizukuIfNeeded) {
        if (closed) return;
        int generation = refreshGeneration.incrementAndGet();
        permissionRequested = false;
        checkingRoot = true;
        detail = "正在检测 Root 权限";
        notifyState();

        // Root managers can take several seconds to answer on devices without Root. Shizuku is
        // independent, so observe it immediately instead of making every authorized user wait
        // for the Root timeout first.
        mainHandler.post(() -> {
            if (!closed && generation == refreshGeneration.get()) {
                observeOrBindAuthorizedShizuku(requestShizukuIfNeeded);
            }
        });

        rootChecker.execute(() -> {
            boolean granted = probeRoot();
            mainHandler.post(() -> {
                if (closed || generation != refreshGeneration.get()) return;
                checkingRoot = false;
                directRoot = granted;
                refreshRootAvailability();
                if (granted) {
                    detail = "Root 已授权";
                    observeOrBindAuthorizedShizuku(false);
                } else if (rootViaShizuku) {
                    detail = "Root 已授权（Shizuku 以 Root 身份运行）";
                    observeOrBindAuthorizedShizuku(requestShizukuIfNeeded);
                } else {
                    // The full transcript is logged and exported; the card only needs the gist.
                    detail = rootProbeReport.startsWith("未检测")
                            ? "Root 不可用，正在检测 Shizuku"
                            : "Root 未授权（详见诊断日志），正在检测 Shizuku";
                    observeOrBindAuthorizedShizuku(requestShizukuIfNeeded);
                }
                notifyState();
            });
        });
    }

    /** Clears a stuck permission/binding attempt and establishes a fresh UserService session. */
    public void reconnectShizuku() {
        if (closed) return;
        if (bindingShizuku.get() || fallbackProbeRunning.get()
                || shizukuStatus == PrivilegeState.ShizukuStatus.CONNECTING) {
            detail = "Shizuku 正在连接，请稍候";
            notifyState();
            return;
        }
        if ((verifiedShizukuService && isLiveService(shizukuService))
                || (shizukuProcessFallback && isShizukuBinderAuthorized())) {
            shizukuStatus = PrivilegeState.ShizukuStatus.READY;
            detail = shizukuProcessFallback
                    ? "Shizuku 已连接（兼容模式），无需重复重连"
                    : "Shizuku 已连接并可用，无需重复重连";
            notifyState();
            return;
        }
        permissionRequested = false;
        bindGeneration.incrementAndGet();
        shizukuService = null;
        verifiedShizukuService = false;
        shizukuProcessFallback = false;
        rebuildingShizuku = true;
        try {
            Shizuku.unbindUserService(userServiceArgs, serviceConnection, true);
        } catch (RuntimeException ignored) {
            // A missing/dead session is expected when recovering from a broken connection.
        }
        shizukuStatus = PrivilegeState.ShizukuStatus.CONNECTING;
        detail = "正在重新建立 Shizuku 连接";
        notifyState();
        mainHandler.postDelayed(() -> {
            if (!closed) observeOrBindAuthorizedShizuku(true);
        }, 250L);
    }

    public ShellResult execute(String command, byte[] stdin, int timeoutSeconds) throws Exception {
        // Only a Root identity that this app obtained through `su` is worth a direct spawn; a
        // Shizuku service running as uid 0 executes the same commands with the same privileges.
        if (directRoot) {
            try {
                Process process = new ProcessBuilder("su", "-c", command).start();
                ShellResult result = ShellProcessRunner.run(process, stdin, timeoutSeconds);
                if (!looksLikeRootLoss(result)) return result;
                directRoot = false;
                refreshRootAvailability();
                detail = "Root 权限已失效";
                notifyState();
                IShellService fallback = shizukuService;
                if (fallback != null && verifiedShizukuService) {
                    return executeWithShizuku(fallback, command, stdin, timeoutSeconds);
                }
                if (shizukuProcessFallback && canUseShizukuProcessFallback()) {
                    return executeWithShizukuProcess(command, stdin, timeoutSeconds);
                }
                throw new SecurityException("Root 权限已失效，请检查授权状态");
            } catch (IOException error) {
                directRoot = false;
                refreshRootAvailability();
                notifyState();
                IShellService fallback = shizukuService;
                if (fallback != null && verifiedShizukuService) {
                    return executeWithShizuku(fallback, command, stdin, timeoutSeconds);
                }
                if (shizukuProcessFallback && canUseShizukuProcessFallback()) {
                    return executeWithShizukuProcess(command, stdin, timeoutSeconds);
                }
                throw new SecurityException("Root 权限已失效，请检查授权状态", error);
            }
        }

        IShellService service = shizukuService;
        if (service != null && verifiedShizukuService
                && shizukuStatus == PrivilegeState.ShizukuStatus.READY) {
            ShellResult result;
            try {
                result = executeWithShizuku(service, command, stdin, timeoutSeconds);
            } catch (Exception serviceError) {
                markShizukuServiceFailed(serviceError);
                throw serviceError;
            }
            if (hasDisconnectedStorage(result) && rebuildShizukuSessionBlocking()) {
                IShellService recovered = shizukuService;
                if (recovered != null && verifiedShizukuService) {
                    return executeWithShizuku(recovered, command, stdin, timeoutSeconds);
                }
            }
            return result;
        }
        if (shizukuProcessFallback && canUseShizukuProcessFallback()) {
            return executeWithShizukuProcess(command, stdin, timeoutSeconds);
        }
        if (rootViaShizuku) {
            throw new SecurityException("Shizuku 服务已断开，请重新连接后再试");
        }
        throw new SecurityException("权限不足，请检查 Shizuku/Root 状态");
    }

    private static boolean looksLikeRootLoss(ShellResult result) {
        if (result.isSuccess()) return false;
        String detail = (result.getStderr() + "\n" + result.getStdout())
                .toLowerCase(Locale.ROOT);
        return detail.contains("permission denied")
                || detail.contains("not allowed")
                || detail.contains("su: inaccessible")
                || detail.contains("su: not found");
    }

    private static boolean hasDisconnectedStorage(ShellResult result) {
        String output = (result.getStderr() + "\n" + result.getStdout())
                .toLowerCase(Locale.ROOT);
        return output.contains("transport endpoint is not connected");
    }

    /** Recreates the Shizuku process so it receives a fresh shared-storage mount namespace. */
    private boolean rebuildShizukuSessionBlocking() {
        if (Looper.myLooper() == Looper.getMainLooper() || closed) return false;
        CountDownLatch latch = new CountDownLatch(1);
        serviceConnectionLatch = latch;
        mainHandler.post(() -> {
            if (closed) {
                latch.countDown();
                return;
            }
            bindGeneration.incrementAndGet();
            shizukuService = null;
            verifiedShizukuService = false;
            shizukuProcessFallback = false;
            rebuildingShizuku = true;
            shizukuStatus = PrivilegeState.ShizukuStatus.CONNECTING;
            detail = "共享存储连接已中断，正在自动重建 Shizuku 会话";
            notifyState();
            try {
                Shizuku.unbindUserService(
                        userServiceArgs, serviceConnection, removeUserServiceOnClose);
            } catch (RuntimeException ignored) {}
            mainHandler.postDelayed(() -> {
                if (closed || serviceConnectionLatch != latch) {
                    latch.countDown();
                    return;
                }
                try {
                    Shizuku.bindUserService(userServiceArgs, serviceConnection);
                } catch (RuntimeException error) {
                    rebuildingShizuku = false;
                    shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
                    detail = "Shizuku 自动重连失败：" + safeMessage(error);
                    latch.countDown();
                    notifyState();
                }
            }, 300L);
        });
        try {
            return latch.await(SHIZUKU_BIND_TIMEOUT_MILLIS + 3_000L, TimeUnit.MILLISECONDS)
                    && ((shizukuService != null && verifiedShizukuService)
                    || shizukuProcessFallback)
                    && shizukuStatus == PrivilegeState.ShizukuStatus.READY;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (serviceConnectionLatch == latch) serviceConnectionLatch = null;
            if (shizukuService == null) rebuildingShizuku = false;
        }
    }

    public boolean isUsingRoot() {
        return rootAvailable;
    }

    /**
     * Identifies the active root implementation without depending on the manager application's
     * package name. Magisk can hide/repackage its manager, while KernelSU and APatch may be used
     * without keeping their manager UI installed, so the privileged runtime directories and
     * command line tools are more reliable signals.
     */
    public String detectRootProvider() {
        if (!rootAvailable) return "";
        String command =
                "if [ -d /data/adb/ksu ] || command -v ksud >/dev/null 2>&1; then\n" +
                "  echo KernelSU\n" +
                "elif [ -d /data/adb/ap ] || command -v apd >/dev/null 2>&1; then\n" +
                "  echo APatch\n" +
                "elif [ -d /data/adb/magisk ] || command -v magisk >/dev/null 2>&1; then\n" +
                "  echo Magisk\n" +
                "else\n" +
                "  echo Root\n" +
                "fi\n";
        try {
            ShellResult result = execute(command, null, 8);
            String provider = result.getStdout().trim();
            if (result.isSuccess() && !provider.isEmpty()) {
                int lineBreak = provider.indexOf('\n');
                return lineBreak >= 0 ? provider.substring(0, lineBreak).trim() : provider;
            }
        } catch (Exception ignored) {
            // Generic Root is still accurate when the implementation cannot be identified.
        }
        return "Root";
    }

    private ShellResult executeWithShizuku(
            IShellService service, String command, byte[] stdin, int timeoutSeconds) throws Exception {
        ExecutorService invoker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "wuwa-shizuku-call");
            thread.setDaemon(true);
            return thread;
        });
        Future<String[]> call = invoker.submit(
                () -> service.execute(command, stdin, timeoutSeconds));
        try {
            String[] raw;
            try {
                raw = call.get(timeoutSeconds + 2L, TimeUnit.SECONDS);
            } catch (TimeoutException error) {
                throw new IOException("Shizuku Shell 调用超时", error);
            } catch (ExecutionException error) {
                Throwable cause = error.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                throw new IOException("Shizuku Shell 调用失败", cause);
            }
            if (raw == null || raw.length < 3) {
                throw new IOException("Shizuku 返回了无效的 Shell 结果");
            }
            int exitCode;
            try {
                exitCode = Integer.parseInt(raw[0]);
            } catch (NumberFormatException error) {
                throw new IOException("Shizuku 返回了无效的退出码", error);
            }
            return new ShellResult(exitCode, raw[1], raw[2]);
        } finally {
            call.cancel(true);
            invoker.shutdownNow();
        }
    }

    /**
     * Compatibility path for devices where Shizuku is authorized but UserService startup is
     * broken by the ROM. It uses the legacy remote-process API only after the normal fast path
     * fails. A stdout marker avoids waitFor/EOF and avoids the slow shared-storage spool used by
     * older recovery attempts.
     */
    private ShellResult executeWithShizukuProcess(
            String command, byte[] stdin, int timeoutSeconds) throws Exception {
        if (!canUseShizukuProcessFallback()) {
            throw new SecurityException("Shizuku 未运行或未授权");
        }
        synchronized (shizukuProcessLock) {
            String token = UUID.randomUUID().toString().replace("-", "");
            String marker = "__WUWA_DONE_" + token + "__";
            String wrappedCommand =
                    "(\n" + command + "\n)\n" +
                    "WUWA_COMMAND_EXIT=$?\n" +
                    "printf '\\n%s%s\\n' \"$WUWA_COMMAND_EXIT\" " +
                    shellQuote(marker) + "\n";
            Process process;
            try {
                Object remote = getShizukuNewProcessMethod().invoke(
                        null,
                        new Object[]{
                                new String[]{"/system/bin/sh", "-c", wrappedCommand},
                                null,
                                null
                        });
                if (!(remote instanceof Process)) {
                    throw new IOException("Shizuku 兼容进程返回类型无效");
                }
                process = (Process) remote;
            } catch (InvocationTargetException error) {
                Throwable cause = error.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                throw new IOException("Shizuku 兼容进程启动失败", cause);
            }
            ShellResult streamed = ShellProcessRunner.run(
                    process, stdin, timeoutSeconds, marker);
            return parseMarkedShizukuResult(streamed, marker);
        }
    }

    static ShellResult parseMarkedShizukuResult(
            ShellResult streamed, String marker) throws IOException {
        String stdout = streamed.getStdout();
        int markerStart = stdout.lastIndexOf(marker);
        if (markerStart < 0) {
            throw new IOException("Shizuku 兼容进程未返回完成标记");
        }
        int valueEnd = markerStart;
        int valueStart = valueEnd;
        while (valueStart > 0 && Character.isDigit(stdout.charAt(valueStart - 1))) {
            valueStart--;
        }
        if (valueEnd == valueStart) {
            throw new IOException("Shizuku 兼容进程返回了无效退出码");
        }
        final int exitCode;
        try {
            exitCode = Integer.parseInt(stdout.substring(valueStart, valueEnd));
        } catch (NumberFormatException error) {
            throw new IOException("Shizuku 兼容进程返回了无效退出码", error);
        }
        int removeStart = valueStart;
        if (removeStart > 0 && stdout.charAt(removeStart - 1) == '\n') removeStart--;
        int removeEnd = markerStart + marker.length();
        if (removeEnd < stdout.length() && stdout.charAt(removeEnd) == '\r') removeEnd++;
        if (removeEnd < stdout.length() && stdout.charAt(removeEnd) == '\n') removeEnd++;
        return new ShellResult(
                exitCode,
                stdout.substring(0, removeStart) + stdout.substring(removeEnd),
                streamed.getStderr());
    }

    private Method getShizukuNewProcessMethod() throws ReflectiveOperationException {
        Method cached = shizukuNewProcessMethod;
        if (cached != null) return cached;
        synchronized (this) {
            cached = shizukuNewProcessMethod;
            if (cached == null) {
                cached = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                cached.setAccessible(true);
                shizukuNewProcessMethod = cached;
            }
            return cached;
        }
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private boolean canUseShizukuProcessFallback() {
        return !closed && isShizukuBinderAuthorized();
    }

    private boolean isShizukuBinderAuthorized() {
        try {
            return Shizuku.pingBinder()
                    && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean isLiveService(IShellService service) {
        try {
            return service != null && service.asBinder() != null
                    && service.asBinder().pingBinder();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void verifyShizukuServiceAsync(IShellService service, int generation) {
        try {
            shizukuProbeWorker.execute(() -> {
                boolean ready = false;
                String failure = null;
                String shellUid = "";
                try {
                    ShellResult probe = executeWithShizuku(
                            service,
                            "[ -d /storage/emulated/0/Android/data ] || exit 73\n" +
                                    "printf 'WUWA_UID=%s\\n' \"$(id -u)\"\n" +
                                    "printf WUWA_USER_SERVICE_OK",
                            null,
                            SHIZUKU_HEALTH_TIMEOUT_SECONDS);
                    ready = probe.isSuccess()
                            && probe.getStdout().contains("WUWA_USER_SERVICE_OK");
                    if (ready) shellUid = parseShellUid(probe.getStdout());
                    if (!ready) failure = probe.getStderr().trim();
                } catch (Exception error) {
                    failure = safeMessage(error);
                }
                boolean probeReady = ready;
                String probeFailure = failure;
                String probeUid = shellUid;
                mainHandler.post(() -> {
                    if (closed || generation != bindGeneration.get()
                            || shizukuService != service) return;
                    if (probeReady) {
                        adoptShizukuUid(probeUid);
                        verifiedShizukuService = true;
                        shizukuProcessFallback = false;
                        shizukuStatus = PrivilegeState.ShizukuStatus.READY;
                        detail = rootViaShizuku
                                ? "Shizuku 已连接（Root 身份）"
                                : "Shizuku 已连接并验证可用";
                        finishConnectionWait();
                        notifyState();
                    } else {
                        shizukuService = null;
                        verifiedShizukuService = false;
                        bindingShizuku.set(false);
                        activateShizukuProcessFallback(
                                generation,
                                "Shizuku UserService 不可用" +
                                        (probeFailure == null || probeFailure.isEmpty()
                                                ? "" : "：" + probeFailure));
                    }
                });
            });
        } catch (RuntimeException error) {
            shizukuService = null;
            verifiedShizukuService = false;
            activateShizukuProcessFallback(generation, "无法验证 Shizuku Shell 服务");
        }
    }

    private void activateShizukuProcessFallback(int generation, String failureDetail) {
        if (closed || !fallbackProbeRunning.compareAndSet(false, true)) return;
        shizukuStatus = PrivilegeState.ShizukuStatus.CONNECTING;
        detail = "正在尝试 Shizuku 兼容连接";
        notifyState();
        try {
            shizukuProbeWorker.execute(() -> {
                boolean ready = false;
                String fallbackError = null;
                String shellUid = "";
                try {
                    ShellResult probe = executeWithShizukuProcess(
                            "UID_NOW=$(id -u)\n" +
                                    "[ -d /storage/emulated/0/Android/data ] || exit 73\n" +
                                    "printf '%s\\nWUWA_STORAGE_OK' \"$UID_NOW\"",
                            null,
                            SHIZUKU_HEALTH_TIMEOUT_SECONDS + 2);
                    String output = probe.getStdout().trim();
                    String uid = output.split("\\r?\\n", 2)[0].trim();
                    ready = probe.isSuccess()
                            && output.contains("WUWA_STORAGE_OK")
                            && ("0".equals(uid) || "2000".equals(uid));
                    if (ready) shellUid = uid;
                    if (!ready) fallbackError = probe.getStderr().trim();
                } catch (Exception error) {
                    fallbackError = safeMessage(error);
                }
                boolean fallbackReady = ready;
                String errorDetail = fallbackError;
                String fallbackUid = shellUid;
                mainHandler.post(() -> {
                    fallbackProbeRunning.set(false);
                    if (closed || generation != bindGeneration.get()
                            || verifiedShizukuService) return;
                    if (fallbackReady) {
                        adoptShizukuUid(fallbackUid);
                        shizukuService = null;
                        shizukuProcessFallback = true;
                        shizukuStatus = PrivilegeState.ShizukuStatus.READY;
                        detail = rootViaShizuku
                                ? "Shizuku 已连接（兼容模式，Root 身份）"
                                : "Shizuku 已连接（兼容模式）";
                    } else {
                        shizukuProcessFallback = false;
                        shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
                        detail = failureDetail +
                                (errorDetail == null || errorDetail.isEmpty()
                                        ? "" : "；兼容连接失败：" + errorDetail);
                    }
                    rebuildingShizuku = false;
                    finishConnectionWait();
                    notifyState();
                });
            });
        } catch (RuntimeException error) {
            fallbackProbeRunning.set(false);
            shizukuProcessFallback = false;
            rebuildingShizuku = false;
            shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
            detail = failureDetail + "：" + safeMessage(error);
            finishConnectionWait();
            notifyState();
        }
    }

    private void markShizukuServiceFailed(Exception error) {
        shizukuService = null;
        verifiedShizukuService = false;
        shizukuProcessFallback = false;
        shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
        detail = "Shizuku Shell 执行失败：" + safeMessage(error) +
                "。已准备兼容连接，请重试本次操作。";
        notifyState();
        int generation = bindGeneration.get();
        mainHandler.post(() -> activateShizukuProcessFallback(generation, detail));
    }

    private void finishConnectionWait() {
        CountDownLatch latch = serviceConnectionLatch;
        if (latch != null) latch.countDown();
    }

    private boolean probeRoot() {
        StringBuilder report = new StringBuilder();
        boolean granted = false;
        for (String candidate : ROOT_SU_CANDIDATES) {
            SuProbe probe = runSu(candidate);
            report.append(candidate).append('=').append(probe.summary).append("; ");
            if (probe.granted) {
                granted = true;
                break;
            }
            // A binary that ran and refused is the authoritative answer: other paths in the
            // candidate list would resolve to the same Root implementation.
            if (probe.ran) break;
        }
        rootProbeReport = report.toString().trim();
        // `event` (not `info`): release builds compile INFO/DEBUG logs out, and this single line
        // is the only evidence available when a user reports "授予了超级用户仍显示未授权".
        AppLogger.event("Root", "Root 探测：" + rootProbeReport);
        return granted;
    }

    /** Recomputes the effective Root capability from the two independent sources. */
    private void refreshRootAvailability() {
        rootAvailable = directRoot || rootViaShizuku;
    }

    /**
     * A Shizuku service started with Root runs every command as uid 0. Treating that as Root
     * availability is what makes "超级用户给了 Shizuku，但 App 显示未授权" disappear: the same
     * privileged file operations are possible without a second `su` grant for this app.
     */
    private void adoptShizukuUid(String uid) {
        boolean asRoot = "0".equals(uid == null ? "" : uid.trim());
        rootViaShizuku = asRoot;
        refreshRootAvailability();
        if (asRoot) {
            if (!rootProbeReport.contains("shizuku=uid0")) {
                rootProbeReport = (rootProbeReport + "; shizuku=uid0").trim();
            }
            AppLogger.event("Root", "Shizuku 以 Root 身份运行，按 Root 可用处理");
        }
    }

    /** Uid reported by the Shizuku health probe, or an empty string when absent. */
    static String parseShellUid(String output) {
        if (output == null) return "";
        for (String line : output.split("\\r?\\n")) {
            String value = line.trim();
            if (value.startsWith("WUWA_UID=")) {
                return value.substring("WUWA_UID=".length()).trim();
            }
        }
        return "";
    }

    /** Accepts a bare "0" line or a full {@code id} line that reports uid 0. */
    static boolean isRootUidOutput(String output) {
        if (output == null) return false;
        for (String line : output.split("\\r?\\n")) {
            String value = line.trim();
            if (value.isEmpty()) continue;
            if ("0".equals(value)) return true;
            if (value.matches("uid=0\\(.*\\).*")) return true;
        }
        return false;
    }

    /** Last Root probe transcript; shown in the diagnostics bundle and in the card detail. */
    public String getRootProbeReport() {
        return rootProbeReport;
    }

    private SuProbe runSu(String binary) {
        long startedAt = android.os.SystemClock.elapsedRealtime();
        Process process;
        try {
            process = new ProcessBuilder(binary, "-c", "id -u").start();
        } catch (Exception error) {
            // Nothing at this path: try the next Root implementation location.
            return new SuProbe(false, false, "unavailable=" + safeMessage(error));
        }
        try {
            ShellResult result = ShellProcessRunner.run(
                    process, null, ROOT_CHECK_TIMEOUT_SECONDS);
            String stdout = result.getStdout().trim();
            String stderr = result.getStderr().trim();
            boolean granted = result.isSuccess() && isRootUidOutput(stdout);
            String summary = "exit=" + result.getExitCode()
                    + ",out=" + limitProbeText(stdout)
                    + (stderr.isEmpty() ? "" : ",err=" + limitProbeText(stderr))
                    + ",ms=" + (android.os.SystemClock.elapsedRealtime() - startedAt);
            return new SuProbe(true, granted, summary);
        } catch (Exception error) {
            // The binary exists and was started but never answered (grant dialog still open).
            // Another candidate path would only raise a second dialog, so report it as a run.
            return new SuProbe(true, false, "timeout=" + safeMessage(error)
                    + ",ms=" + (android.os.SystemClock.elapsedRealtime() - startedAt));
        }
    }

    private static String limitProbeText(String value) {
        if (value == null) return "";
        String normalized = value.replace('\r', ' ').replace('\n', '|').trim();
        return normalized.length() <= 120 ? normalized : normalized.substring(0, 120) + "…";
    }

    private static final class SuProbe {
        final boolean ran;
        final boolean granted;
        final String summary;

        SuProbe(boolean ran, boolean granted, String summary) {
            this.ran = ran;
            this.granted = granted;
            this.summary = summary;
        }
    }

    private void onShizukuBinderReceived() {
        mainHandler.post(() -> {
            if (!closed) observeOrBindAuthorizedShizuku(!checkingRoot && !rootAvailable);
        });
    }

    private void observeOrBindAuthorizedShizuku(boolean requestIfNeeded) {
        try {
            if (!Shizuku.pingBinder()) {
                bindingShizuku.set(false);
                shizukuService = null;
                verifiedShizukuService = false;
                shizukuProcessFallback = false;
                shizukuStatus = PrivilegeState.ShizukuStatus.NOT_RUNNING;
                if (rootViaShizuku) {
                    rootViaShizuku = false;
                    refreshRootAvailability();
                }
                if (!rootAvailable) detail = "Shizuku 未启动";
                return;
            }
            if (Shizuku.isPreV11()) {
                shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
                if (!rootAvailable) detail = "Shizuku 版本过低，请升级至 v11 或更高版本";
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                if (shizukuProcessFallback && isShizukuBinderAuthorized()) {
                    shizukuStatus = PrivilegeState.ShizukuStatus.READY;
                    detail = "Shizuku 已连接（兼容模式）";
                    return;
                }
                if (verifiedShizukuService && isLiveService(shizukuService)) {
                    shizukuStatus = PrivilegeState.ShizukuStatus.READY;
                    detail = "Shizuku 已连接并验证可用";
                    return;
                }
                bindShizukuService();
                return;
            }

            bindingShizuku.set(false);
            shizukuService = null;
            verifiedShizukuService = false;
            shizukuProcessFallback = false;
            if (!requestIfNeeded) {
                shizukuStatus = PrivilegeState.ShizukuStatus.WAITING_PERMISSION;
                return;
            }
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                shizukuStatus = PrivilegeState.ShizukuStatus.DENIED;
                detail = "Shizuku 授权被拒绝。请在 Shizuku 的“已授权应用”中允许本 App，" +
                        "然后返回并点击重新连接。";
            } else if (!permissionRequested) {
                permissionRequested = true;
                shizukuStatus = PrivilegeState.ShizukuStatus.WAITING_PERMISSION;
                detail = "等待 Shizuku 授权";
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST);
            }
        } catch (RuntimeException error) {
            bindingShizuku.set(false);
            shizukuService = null;
            verifiedShizukuService = false;
            shizukuProcessFallback = false;
            shizukuStatus = PrivilegeState.ShizukuStatus.ERROR;
            if (!rootAvailable) {
                detail = "Shizuku 检测失败：" + safeMessage(error);
            }
        } finally {
            notifyState();
        }
    }

    private void bindShizukuService() {
        if (verifiedShizukuService && isLiveService(shizukuService)) {
            shizukuStatus = PrivilegeState.ShizukuStatus.READY;
            notifyState();
            return;
        }
        if (shizukuProcessFallback && isShizukuBinderAuthorized()) {
            shizukuStatus = PrivilegeState.ShizukuStatus.READY;
            notifyState();
            return;
        }
        if (!bindingShizuku.compareAndSet(false, true)) return;
        shizukuStatus = PrivilegeState.ShizukuStatus.CONNECTING;
        detail = "正在连接 Shizuku Shell 服务";
        notifyState();
        int generation = bindGeneration.incrementAndGet();
        try {
            Shizuku.bindUserService(userServiceArgs, serviceConnection);
            mainHandler.postDelayed(() -> {
                if (closed || generation != bindGeneration.get()
                        || verifiedShizukuService || shizukuProcessFallback) return;
                bindingShizuku.set(false);
                activateShizukuProcessFallback(
                        generation,
                        "Shizuku UserService 连接超时");
            }, SHIZUKU_BIND_TIMEOUT_MILLIS);
        } catch (RuntimeException error) {
            bindingShizuku.set(false);
            int failedGeneration = bindGeneration.get();
            activateShizukuProcessFallback(
                    failedGeneration,
                    "Shizuku UserService 连接失败：" + safeMessage(error));
        }
    }

    private void notifyState() {
        Listener current = listener;
        if (current == null || closed) return;
        PrivilegeState state = getState();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            current.onPrivilegeStateChanged(state);
        } else {
            mainHandler.post(() -> {
                Listener latest = listener;
                if (latest != null && !closed) latest.onPrivilegeStateChanged(getState());
            });
        }
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    @Override
    public void close() {
        closeInternal(removeUserServiceOnClose);
    }

    public void closePreservingUserService() {
        closeInternal(false);
    }

    private void closeInternal(boolean removeUserService) {
        if (closed) return;
        closed = true;
        refreshGeneration.incrementAndGet();
        bindGeneration.incrementAndGet();
        listener = null;
        rootChecker.shutdownNow();
        shizukuProbeWorker.shutdownNow();
        bindingShizuku.set(false);
        fallbackProbeRunning.set(false);
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
        } catch (RuntimeException ignored) {}
        try {
            Shizuku.removeBinderDeadListener(binderDeadListener);
        } catch (RuntimeException ignored) {}
        try {
            Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        } catch (RuntimeException ignored) {}
        try {
            if (shizukuService != null) {
                Shizuku.unbindUserService(
                        userServiceArgs, serviceConnection, removeUserService);
            }
        } catch (RuntimeException ignored) {}
        shizukuService = null;
        verifiedShizukuService = false;
        shizukuProcessFallback = false;
    }
}

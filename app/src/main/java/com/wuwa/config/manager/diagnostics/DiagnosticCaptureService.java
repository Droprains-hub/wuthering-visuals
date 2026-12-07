package com.wuwa.config.manager.diagnostics;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import com.wuwa.config.manager.BuildConfig;
import com.wuwa.config.manager.MainActivity;
import com.wuwa.config.manager.privilege.PrivilegeManager;
import com.wuwa.config.manager.privilege.PrivilegeState;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipOutputStream;

/**
 * Hidden diagnostic capture session. Triggered by tapping the Settings tab seven times.
 * Writes a single zip under Download/Wuwa CFBP/Diagnostic when the user taps the notification's
 * stop action. There is deliberately no automatic timeout: the user decides when to stop.
 */
public final class DiagnosticCaptureService extends Service {
    public static final String ACTION_START = "com.wuwa.config.manager.DIAG_START";
    public static final String ACTION_STOP = "com.wuwa.config.manager.DIAG_STOP";
    private static final String TAG = "WuwaDiagnostic";
    private static final String CHANNEL_ID = "wuwa_diagnostics";
    private static final int NOTIFICATION_ID = 9102;
    private static final long MAX_ENTRY_BYTES = 32L * 1024 * 1024;
    private static final long TAIL_BYTES = 8L * 1024 * 1024;
    private static final String PREFS = "wuwa_config_preferences";
    private static final String KEY_SELECTED_PACKAGE = "selected_package";

    public static volatile boolean running;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "wuwa-diagnostic");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private PrivilegeManager privilege;
    private File sessionDir;
    private String packageName;
    private volatile boolean stopRequested;
    private volatile boolean logcatStarted;

    public static void start(android.content.Context context) {
        Intent intent = new Intent(context, DiagnosticCaptureService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopCapture();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        running = true;
        startForegroundCompat(buildNotification(
                "正在记录诊断日志", "复现问题后点“停止并导出”"));
        worker.execute(this::startSession);
        return START_NOT_STICKY;
    }

    private void startSession() {
        try {
            packageName = currentPackage();
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                    .format(new Date());
            File base = getExternalFilesDir("diagnostics");
            if (base == null) base = new File(getFilesDir(), "diagnostics");
            if (!base.isDirectory() && !base.mkdirs()) {
                throw new IOException("无法创建诊断目录");
            }
            sessionDir = new File(base, "诊断_" + stamp);
            if (!sessionDir.isDirectory() && !sessionDir.mkdirs()) {
                throw new IOException("无法创建诊断会话目录");
            }
            writeText("device.txt", deviceInfo());
            writeText("settings.txt", settingsInfo());
            writeText("summary.txt", "诊断会话已开始\n"
                    + "开始时间：" + new Date() + "\n"
                    + "包名：" + packageName + "\n"
                    + "提示：通知栏点“停止并导出”后生成 zip。\n");

            copyAppLogs();
            privilege = new PrivilegeManager(this);
            privilege.setListener(state -> { });
            privilege.refresh();
            boolean ready = false;
            for (int i = 0; i < 30; i++) {
                if (stopRequested) break;
                PrivilegeState state = privilege.getState();
                if (state != null && state.isReady()) {
                    ready = true;
                    break;
                }
                Thread.sleep(500L);
            }
            writeText("privilege.txt", "ready=" + ready + "\n"
                    + "state=" + describe(privilege.getState()) + "\n"
                    + "root_probe=" + privilege.getRootProbeReport() + "\n");
            if (ready) {
                startLogcat();
                snapshotAll("start");
            }
            updateNotification("正在记录诊断日志",
                    ready ? "已开始采集，复现问题后点“停止并导出”"
                            : "未获得 Root/Shizuku，仅记录 App 日志");
        } catch (Throwable error) {
            Log.e(TAG, "start failed", error);
            writeText("error.txt", "启动诊断失败：\n" + Log.getStackTraceString(error));
            updateNotification("诊断记录启动失败", "点“停止并导出”查看错误信息");
        }
    }

    private void stopCapture() {
        if (stopRequested) return;
        stopRequested = true;
        worker.execute(() -> {
            try {
                if (privilege != null) {
                    stopLogcat();
                    snapshotAll("stop");
                }
                copyAppLogs();
                if (privilege != null && sessionDir != null) {
                    try {
                        privilege.execute("chmod -R a+rX " + q(sessionDir.getAbsolutePath())
                                + " 2>/dev/null || true", null, 20);
                    } catch (Throwable ignored) { }
                }
                writeSummary();
                File zip = createZip();
                if (zip != null) {
                    String saved;
                    try {
                        saved = publishToDownloads(zip);
                    } catch (Throwable exportError) {
                        Log.e(TAG, "publish to Downloads failed", exportError);
                        writeText("export_error.txt",
                                "publishToDownloads failed:\n"
                                        + Log.getStackTraceString(exportError));
                        try {
                            saved = publishToAppExternal(zip);
                        } catch (Throwable externalError) {
                            Log.e(TAG, "publish to app external failed", externalError);
                            saved = publishToInternal(zip);
                        }
                    }
                    toast("诊断包已保存到：" + saved);
                    writeText("export.txt", "zip=" + saved + "\n");
                } else {
                    toast("诊断包生成失败");
                }
            } catch (Throwable error) {
                Log.e(TAG, "stop/export failed", error);
                writeText("error.txt", "导出失败：\n" + Log.getStackTraceString(error));
                toast("诊断包导出失败：" + error.getMessage());
            } finally {
                running = false;
                try {
                    if (privilege != null) privilege.close();
                } catch (Throwable ignored) { }
                privilege = null;
                stopForegroundCompat();
                stopSelf();
            }
        });
    }

    private void startLogcat() {
        if (privilege == null || sessionDir == null) return;
        String script = "S=" + q(sessionDir.getAbsolutePath()) + "\n"
                + "mkdir -p \"$S\"\n"
                + "chmod 0777 \"$S\" 2>/dev/null || true\n"
                + "nohup logcat -b main,system,crash,events -v threadtime "
                + "> \"$S/logcat.txt\" 2>&1 &\n"
                + "echo $! > \"$S/logcat.pid\"\n";
        try {
            privilege.execute(script, null, 20);
            logcatStarted = true;
        } catch (Throwable error) {
            writeText("logcat_error.txt", "启动 logcat 失败：\n"
                    + Log.getStackTraceString(error));
        }
    }

    private void stopLogcat() {
        if (!logcatStarted || privilege == null || sessionDir == null) return;
        String script = "S=" + q(sessionDir.getAbsolutePath()) + "\n"
                + "if [ -f \"$S/logcat.pid\" ]; then "
                + "kill $(cat \"$S/logcat.pid\") 2>/dev/null || true; fi\n"
                + "sleep 1\n"
                + "logcat -d -b main,system,crash,events -v threadtime "
                + "> \"$S/logcat_tail.txt\" 2>&1 || true\n";
        try {
            privilege.execute(script, null, 20);
        } catch (Throwable ignored) { }
    }

    private void snapshotAll(String phase) {
        if (privilege == null || sessionDir == null) return;
        String script = "S=" + q(sessionDir.getAbsolutePath()) + "\n"
                + "G=/storage/emulated/0/Android/data/" + q(packageName) + "\n"
                + "PKG=" + q(packageName) + "\n"
                + "mkdir -p \"$S/config\" \"$S/hook\" \"$S/game_logs\" "
                + "\"$S/lsposed\" \"$S/process\" \"$S/crash\"\n"
                + "cp -f \"$G/files/UE4Game/Client/UE4CommandLine.txt\" \"$S/config/\" 2>/dev/null || true\n"
                + "cp -f \"$G/files/UE4Game/Client/Client/Saved/Config/Android/\"*.ini \"$S/config/\" 2>/dev/null || true\n"
                + "for f in \"$G/files/wuwa_hook/\"*; do [ -f \"$f\" ] && cp -f \"$f\" \"$S/hook/\" 2>/dev/null; done\n"
                + "find \"$G/files/UE4Game/Client/Client/Saved/Logs\" -maxdepth 1 -type f "
                + "-exec cp -f {} \"$S/game_logs/\" \\; 2>/dev/null || true\n"
                + "find \"$G/files/UE4Game/Client/Client/Saved/Crashes\" -maxdepth 2 -type f "
                + "-exec cp -f {} \"$S/game_logs/\" \\; 2>/dev/null || true\n"
                + "if [ -d /data/adb/lspd/log ]; then for f in /data/adb/lspd/log/*; do "
                + "[ -f \"$f\" ] && tail -c 4194304 \"$f\" > \"$S/lsposed/$(basename \"$f\")\" "
                + "2>/dev/null; done; fi\n"
                + "cp -f /data/adb/lspd/config/modules_config.db* \"$S/lsposed/\" 2>/dev/null || true\n"
                + "PID=$(pidof \"$PKG\" | awk '{print $1}')\n"
                + "if [ -n \"$PID\" ]; then "
                + "cat /proc/$PID/status > \"$S/process/status.txt\" 2>/dev/null; "
                + "cat /proc/$PID/cmdline > \"$S/process/cmdline.txt\" 2>/dev/null; "
                + "grep -E 'libUE4|libwuwa_hook|libc.so' /proc/$PID/maps "
                + "> \"$S/process/maps.txt\" 2>/dev/null; fi\n"
                + "for f in $(ls -t /data/tombstones/tombstone_* 2>/dev/null | head -3); do "
                + "cp -f \"$f\" \"$S/crash/\" 2>/dev/null; done\n"
                + "echo phase=" + q(phase) + " > \"$S/snapshot_" + phase + ".txt\"\n"
                + "chmod -R a+rX \"$S\" 2>/dev/null || true\n";
        try {
            privilege.execute(script, null, 60);
        } catch (Throwable error) {
            writeText("snapshot_error.txt", "快照失败（" + phase + "）：\n"
                    + Log.getStackTraceString(error));
        }
    }

    private void copyAppLogs() {
        if (sessionDir == null) return;
        try {
            File outDir = new File(sessionDir, "app_logs");
            if (!outDir.isDirectory()) outDir.mkdirs();
            File logDir = new File(getFilesDir(), "logs");
            File[] files = logDir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isFile()) copy(file, new File(outDir, file.getName()));
                }
            }
            File prefsDir = new File(getFilesDir().getParentFile(), "shared_prefs");
            File[] prefs = prefsDir.listFiles();
            if (prefs != null) {
                File prefsOut = new File(sessionDir, "shared_prefs");
                if (!prefsOut.isDirectory()) prefsOut.mkdirs();
                for (File file : prefs) {
                    if (file.isFile()) copy(file, new File(prefsOut, file.getName()));
                }
            }
        } catch (Throwable error) {
            writeText("app_logs_error.txt", Log.getStackTraceString(error));
        }
    }

    private void writeSummary() {
        if (sessionDir == null) return;
        StringBuilder summary = new StringBuilder();
        summary.append("鸣潮画质助手诊断摘要\n");
        summary.append("生成时间：").append(new Date()).append("\n\n");
        summary.append(deviceInfo()).append("\n");
        summary.append(settingsInfo()).append("\n");
        appendIfExists(summary, "privilege.txt");
        appendIfExists(summary, "hook/state.txt");
        appendIfExists(summary, "config/UE4CommandLine.txt");
        appendIfExists(summary, "snapshot_start.txt");
        appendIfExists(summary, "snapshot_stop.txt");
        summary.append("\n文件清单：\n");
        appendFileList(summary, sessionDir, "");
        writeText("summary.txt", summary.toString());
    }

    private void appendIfExists(StringBuilder out, String relative) {
        File file = new File(sessionDir, relative);
        if (!file.isFile()) return;
        out.append("\n--- ").append(relative).append(" ---\n");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) > 0 && total < 200_000) {
                out.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
                total += count;
            }
        } catch (IOException ignored) { }
        out.append("\n");
    }

    private void appendFileList(StringBuilder out, File dir, String prefix) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) {
                appendFileList(out, file, prefix + file.getName() + "/");
            } else {
                out.append(prefix).append(file.getName())
                        .append(" (").append(file.length()).append("B)\n");
            }
        }
    }

    private File createZip() throws IOException {
        if (sessionDir == null) return null;
        File zip = new File(getCacheDir(), sessionDir.getName() + ".zip");
        try {
            writeZip(zip);
            return zip;
        } catch (IOException cacheError) {
            // 部分机型 cache 分区很小，日志稍大就写不下；静默改写到外部私有目录。
            Log.w(TAG, "zip to cache failed, retry external", cacheError);
            File fallbackDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (fallbackDir == null) fallbackDir = getFilesDir();
            File fallback = new File(fallbackDir, sessionDir.getName() + ".zip");
            writeZip(fallback);
            return fallback;
        }
    }

    private void writeZip(File zip) throws IOException {
        File parent = zip.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建压缩包目录");
        }
        if (zip.exists() && !zip.delete()) {
            throw new IOException("无法覆盖旧的压缩包");
        }
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            zipDirectory(sessionDir, "", out);
        }
    }

    private void zipDirectory(File dir, String prefix, ZipOutputStream out) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) return;
        byte[] buffer = new byte[8192];
        for (File file : files) {
            String name = prefix + file.getName();
            if (file.isDirectory()) {
                zipDirectory(file, prefix + file.getName() + "/", out);
            } else {
                try (InputStream input = new FileInputStream(file)) {
                    out.putNextEntry(new java.util.zip.ZipEntry(name));
                    // 单个文件超过 32MB（通常是长时间抓的 logcat）只保留末尾 8MB，
                    // 否则压缩包可能撑爆 cache 分区导致整个导出失败。
                    long length = file.length();
                    if (length > MAX_ENTRY_BYTES) {
                        long want = length - TAIL_BYTES;
                        long got = input.skip(want);
                        while (got < want) {
                            long step = input.skip(want - got);
                            if (step <= 0L) break;
                            got += step;
                        }
                    }
                    int count;
                    while ((count = input.read(buffer)) > 0) out.write(buffer, 0, count);
                    out.closeEntry();
                } catch (IOException error) {
                    Log.w(TAG, "skip unreadable diagnostic file: " + file, error);
                    try { out.closeEntry(); } catch (IOException ignored) { }
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    private String publishToDownloads(File zip) throws IOException {
        String name = sessionDir.getName() + ".zip";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Wuwa CFBP/Diagnostic");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            }
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("无法创建 Download 条目");
            try {
                try (InputStream input = new FileInputStream(zip);
                     OutputStream output = resolver.openOutputStream(uri)) {
                    if (output == null) throw new IOException("无法写入 Download");
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    resolver.update(uri, done, null, null);
                }
                return "Download/Wuwa CFBP/Diagnostic/" + name;
            } catch (Throwable writeError) {
                // 写失败时删掉这个空条目，避免 Download 里留下一堆 0 字节压缩包。
                try { resolver.delete(uri, null, null); } catch (Throwable ignored) { }
                throw writeError instanceof IOException
                        ? (IOException) writeError : new IOException(writeError);
            }
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "Wuwa CFBP/Diagnostic");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建 Download 目录");
        File target = new File(dir, name);
        copy(zip, target);
        return target.getAbsolutePath();
    }

    /** 最后兜底：应用私有目录，任何机型都写得进去（用户可从文件管理访问）。 */
    private String publishToInternal(File zip) throws IOException {
        File dir = new File(getFilesDir(), "Diagnostic");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建应用内部诊断目录");
        }
        File target = new File(dir, zip.getName());
        copy(zip, target);
        return target.getAbsolutePath();
    }

    private String publishToAppExternal(File zip) throws IOException {
        File base = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (base == null) base = new File(getFilesDir(), "Download");
        File dir = new File(base, "Wuwa CFBP/Diagnostic");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建应用外部 Download 目录");
        }
        File target = new File(dir, zip.getName());
        copy(zip, target);
        return target.getAbsolutePath();
    }

    private String deviceInfo() {
        return "型号：" + Build.MANUFACTURER + " " + Build.MODEL + "\n"
                + "Android：" + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\n"
                + "ABI：" + (Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown") + "\n"
                + "指纹：" + Build.FINGERPRINT + "\n"
                + "App：" + getPackageName() + " " + BuildConfig.VERSION_NAME
                + " (" + BuildConfig.VERSION_CODE + ")\n";
    }

    private String settingsInfo() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        StringBuilder out = new StringBuilder();
        out.append("selected_package=").append(prefs.getString(KEY_SELECTED_PACKAGE, ""))
                .append("\nselected_preset=").append(prefs.getString("selected_preset", ""))
                .append("\nforce_quality_hook_enabled=")
                .append(prefs.getBoolean("force_quality_hook_enabled", false))
                .append("\nforce_quality_hook_mode=")
                .append(prefs.getString("force_quality_hook_mode", ""))
                .append("\nforce_quality_native_120=")
                .append(prefs.getBoolean("force_quality_native_120", false))
                .append("\nforce_quality_target_fps=")
                .append(prefs.getInt("force_quality_target_fps", 120))
                .append("\n");
        return out.toString();
    }

    private String currentPackage() {
        String value = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(KEY_SELECTED_PACKAGE, "");
        return value == null || value.trim().isEmpty()
                ? "com.kurogame.mingchao" : value.trim();
    }

    private static String describe(PrivilegeState state) {
        if (state == null) return "null";
        return "checkingRoot=" + state.isCheckingRoot()
                + ",root=" + state.isRootAvailable()
                + ",shizuku=" + state.getShizukuStatus()
                + ",detail=" + state.getDetail();
    }

    private void writeText(String relative, String text) {
        if (sessionDir == null) return;
        try {
            File file = new File(sessionDir, relative);
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            try (OutputStream output = new FileOutputStream(file, true)) {
                output.write(text.getBytes(StandardCharsets.UTF_8));
                output.write('\n');
            }
        } catch (IOException error) {
            Log.w(TAG, "write " + relative + " failed", error);
        }
    }

    private void updateNotification(String title, String text) {
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(title, text));
        } catch (Throwable ignored) { }
    }

    private void toast(String text) {
        mainHandler.post(() -> {
            try {
                Toast.makeText(this, text, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
                // 个别 ROM 在服务停止后禁止弹 Toast，忽略即可，不影响已保存的诊断包。
            }
        });
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "诊断日志", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("用于记录鸣潮画质助手问题诊断日志");
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(String title, String text) {
        Intent stop = new Intent(this, DiagnosticCaptureService.class)
                .setAction(ACTION_STOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop, flags);
        PendingIntent openIntent = PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class), flags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(openIntent)
                .addAction(0, "停止并导出", stopIntent)
                .build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    private static String q(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static void copy(File source, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        try (InputStream input = new FileInputStream(source);
             OutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
        }
    }

    @Override
    public void onDestroy() {
        if (running && !stopRequested) {
            stopRequested = true;
            try {
                if (privilege != null) stopLogcat();
            } catch (Throwable ignored) { }
        }
        running = false;
        try {
            if (privilege != null) privilege.close();
        } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

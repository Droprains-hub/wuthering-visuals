package com.wuwa.config.manager.hook;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

/**
 * libxposed API 102 module entry point.
 *
 * <p>LSPosed loads this class inside the game process; the native payload is extracted from this
 * module APK and loaded with an absolute path (System.loadLibrary cannot see it inside a module).
 * The native worker installs three inline hooks on libUE4.so (3.8.0 / arm64-v8a) and records its
 * progress in the game's external files dir, where the app reads it back.</p>
 */
public final class MainHook extends XposedModule {
    private static final String TAG = "WuwaHook";
    private static final String TARGET_PACKAGE = "com.kurogame.mingchao";
    private static final String MODULE_PACKAGE = "com.wuwa.config.manager";
    private static final String ASSET_PATH = "assets/hook/arm64-v8a/libwuwa_hook.so";
    private static final String LIB_NAME = "libwuwa_hook.so";

    private static volatile boolean loaded;
    private static volatile boolean toastsShown;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        Log.i(TAG, "module loaded");
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (param == null || !TARGET_PACKAGE.equals(param.getPackageName())) return;
        if (!param.isFirstPackage()) return;
        Thread loader = new Thread(MainHook::loadIntoGame, "wuwa-hook-loader");
        loader.setDaemon(true);
        loader.start();
    }

    private static void loadIntoGame() {
        Context context = null;
        for (int attempt = 0; attempt < 1200 && context == null; attempt++) {
            try {
                Class<?> activityThread = Class.forName("android.app.ActivityThread");
                Object application = activityThread
                        .getMethod("currentApplication")
                        .invoke(null);
                if (application instanceof Context) context = (Context) application;
            } catch (Throwable ignored) {
                // The application object is created a little after onPackageReady.
            }
            if (context == null) sleep(50L);
        }
        if (context == null) {
            Log.e(TAG, "could not obtain game context");
            return;
        }
        String processName = currentProcessName();
        if (!TARGET_PACKAGE.equals(processName)) {
            Log.i(TAG, "skip secondary process: " + processName);
            return;
        }
        showStartupToasts(context);
        try {
            load(context);
        } catch (Throwable error) {
            Log.e(TAG, "payload load failed", error);
        }
    }

    private static void showStartupToasts(Context context) {
        if (toastsShown) return;
        toastsShown = true;
        final String[] messages = {
                "华风夏韵，洛水天依",
                "哔哩哔哩：云熙遇椿",
                "免费资源，禁止倒卖",
        };
        Handler handler = new Handler(Looper.getMainLooper());
        for (int index = 0; index < messages.length; index++) {
            final String message = messages[index];
            handler.postDelayed(() -> {
                try {
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show();
                    Log.i(TAG, "toast shown: " + message);
                } catch (Throwable error) {
                    Log.w(TAG, "toast failed", error);
                }
            }, 10_000L + index * 5_000L);
        }
    }

    private static String currentProcessName() {
        try (java.io.FileInputStream input = new java.io.FileInputStream("/proc/self/cmdline")) {
            byte[] buffer = new byte[256];
            int count = input.read(buffer);
            if (count <= 0) return "";
            int end = 0;
            while (end < count && buffer[end] != 0) end++;
            return new String(buffer, 0, end, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception error) {
            return "";
        }
    }

    private static synchronized void load(Context context) throws Exception {
        if (loaded) return;
        String abi = Build.SUPPORTED_ABIS.length == 0 ? "" : Build.SUPPORTED_ABIS[0];
        if (!"arm64-v8a".equals(abi)) {
            Log.e(TAG, "unsupported ABI: " + abi);
            return;
        }

        File library = new File(context.getCodeCacheDir(), LIB_NAME);
        if (library.exists() && !library.delete()) {
            throw new IOException("cannot remove cached payload");
        }
        extractAsset(moduleApk(context), library);
        System.load(library.getAbsolutePath());

        File directory = new File(context.getExternalFilesDir(null), "wuwa_hook");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            directory = new File(context.getCacheDir(), "wuwa_hook");
            //noinspection ResultOfMethodCallIgnored
            directory.mkdirs();
        }
        setConfigPaths(
                new File(directory, "state.txt").getAbsolutePath(),
                new File(directory, "enabled").getAbsolutePath(),
                new File(directory, "mode").getAbsolutePath(),
                new File(directory, "native120").getAbsolutePath(),
                new File(directory, "targetfps").getAbsolutePath());
        loaded = true;
        Log.i(TAG, "payload loaded: " + library);
    }

    private static File moduleApk(Context context) throws Exception {
        // Preferred: ask PackageManager for the module APK. Under libxposed the module class
        // loader has no ProtectionDomain/CodeSource, so the old trick returns a null.
        try {
            ApplicationInfo info = context.getPackageManager()
                    .getApplicationInfo(MODULE_PACKAGE, 0);
            File apk = new File(info.sourceDir);
            Log.i(TAG, "module apk via PackageManager: " + apk + " size=" + apk.length());
            if (apk.isFile()) return apk;
        } catch (Throwable error) {
            Log.w(TAG, "PackageManager module lookup failed", error);
        }
        ProtectionDomain domain = MainHook.class.getProtectionDomain();
        CodeSource codeSource = domain == null ? null : domain.getCodeSource();
        if (codeSource != null) {
            File file = new File(codeSource.getLocation().toURI());
            Log.i(TAG, "module apk via code source: " + file + " size=" + file.length());
            if (file.isFile()) return file;
        }
        URL resource = MainHook.class.getClassLoader()
                .getResource("META-INF/xposed/java_init.list");
        Log.i(TAG, "module resource: " + resource);
        if (resource != null && "jar".equals(resource.getProtocol())) {
            String path = resource.getPath();
            int separator = path.indexOf("!/");
            if (separator > 0) {
                String apkPath = path.substring(0, separator);
                if (apkPath.startsWith("file:")) apkPath = apkPath.substring(5);
                File file = new File(apkPath);
                Log.i(TAG, "module apk via resource: " + file + " size=" + file.length());
                if (file.isFile()) return file;
            }
        }
        throw new IOException("cannot locate module APK");
    }

    private static void extractAsset(File apk, File destination) throws IOException {
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry entry = zip.getEntry(ASSET_PATH);
            if (entry == null) throw new IOException("payload asset missing: " + ASSET_PATH);
            try (InputStream input = zip.getInputStream(entry);
                 OutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    if (count > 0) output.write(buffer, 0, count);
                }
            }
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static native void setConfigPaths(
            String statePath, String flagPath, String modePath, String native120Path,
            String targetFpsPath);

    private static native void shutdown();
}

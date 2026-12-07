package com.wuwa.config.manager.device;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.text.TextUtils;

import java.util.Locale;

/** Reads static hardware labels without coupling them to an Activity. */
public final class DeviceInformation {
    private DeviceInformation() {}

    public static String model(String unknownValue) {
        String manufacturer = clean(Build.MANUFACTURER);
        String model = clean(Build.MODEL);
        if (model.isEmpty()) model = unknownValue;
        if (!manufacturer.isEmpty()
                && !model.toLowerCase(Locale.ROOT)
                .startsWith(manufacturer.toLowerCase(Locale.ROOT))) {
            model = manufacturer + " " + model;
        }
        return model;
    }

    public static String processor(String unknownValue) {
        String processor;
        if (Build.VERSION.SDK_INT >= 31) {
            processor = (clean(Build.SOC_MANUFACTURER) + " " + clean(Build.SOC_MODEL)).trim();
        } else {
            processor = clean(Build.HARDWARE);
        }
        return processor.isEmpty() ? unknownValue : processor;
    }

    public static String processorModel(String unknownValue) {
        String processor;
        String manufacturer;
        if (Build.VERSION.SDK_INT >= 31) {
            processor = clean(Build.SOC_MODEL);
            manufacturer = clean(Build.SOC_MANUFACTURER);
        } else {
            processor = clean(Build.HARDWARE);
            manufacturer = "";
        }
        if (processor.isEmpty()) return unknownValue;
        String prefix = manufacturer.toLowerCase(Locale.ROOT) + " ";
        if (!manufacturer.isEmpty()
                && processor.toLowerCase(Locale.ROOT).startsWith(prefix)) {
            processor = processor.substring(prefix.length()).trim();
        }
        return processor.isEmpty() ? unknownValue : processor;
    }

    /** Logical CPU cores currently available to the app; screens show it next to the SoC model. */
    public static int coreCount() {
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    public static String primaryArchitecture(String unknownValue) {
        return Build.SUPPORTED_ABIS.length == 0 ? unknownValue : Build.SUPPORTED_ABIS[0];
    }

    /** Linux kernel release reported by the runtime, e.g. {@code 6.6.89-android15-...}. */
    public static String kernelVersion(String unknownValue) {
        String version = clean(System.getProperty("os.version"));
        return version.isEmpty() ? unknownValue : version;
    }

    /** SELinux enforcement state; {@code /sys/fs/selinux/enforce} is readable on AOSP kernels. */
    public static String selinuxMode(String unknownValue) {
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.FileReader("/sys/fs/selinux/enforce"))) {
            String line = reader.readLine();
            if (line != null) {
                String value = line.trim();
                if ("1".equals(value)) return "Enforcing";
                if ("0".equals(value)) return "Permissive";
            }
        } catch (Exception ignored) {
            // Kernel builds without a readable selinux node fall through to the unknown label.
        }
        return unknownValue;
    }

    public static String formatMemoryGigabytes(long bytes, Locale locale) {
        double gigabytes = Math.max(0L, bytes) / 1_000_000_000d;
        double rounded = Math.rint(gigabytes);
        if (Math.abs(gigabytes - rounded) < 0.08d) {
            return String.format(locale, "%.0f GB", rounded);
        }
        return String.format(locale, "%.1f GB", gigabytes);
    }

    public static String gpuRenderer(String unknownValue) {
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY) return unknownValue;
        int[] versions = new int[2];
        if (!EGL14.eglInitialize(display, versions, 0, versions, 1)) return unknownValue;

        int[] attributes = {
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        try {
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)
                    || count[0] == 0) return unknownValue;
            int[] surfaceAttributes = {
                    EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE
            };
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttributes, 0);
            int[] contextAttributes = {
                    EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE
            };
            context = EGL14.eglCreateContext(
                    display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttributes, 0);
            if (surface == EGL14.EGL_NO_SURFACE || context == EGL14.EGL_NO_CONTEXT
                    || !EGL14.eglMakeCurrent(display, surface, surface, context)) {
                return unknownValue;
            }
            String renderer = GLES20.glGetString(GLES20.GL_RENDERER);
            return TextUtils.isEmpty(renderer) ? unknownValue : renderer.trim();
        } finally {
            EGL14.eglMakeCurrent(
                    display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
        }
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}

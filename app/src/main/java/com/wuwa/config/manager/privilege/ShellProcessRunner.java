package com.wuwa.config.manager.privilege;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import rikka.shizuku.ShizukuRemoteProcess;

final class ShellProcessRunner {
    private static final int MAX_OUTPUT_BYTES = 1024 * 1024;

    private ShellProcessRunner() {}

    static ShellResult run(Process process, byte[] stdin, int timeoutSeconds) throws Exception {
        return run(process, stdin, timeoutSeconds, null);
    }

    static ShellResult run(
            Process process, byte[] stdin, int timeoutSeconds, String completionMarker)
            throws Exception {
        if (timeoutSeconds <= 0) throw new IllegalArgumentException("timeoutSeconds <= 0");

        InputStream stdoutStream = process.getInputStream();
        InputStream stderrStream = process.getErrorStream();
        OutputStream stdinStream = process.getOutputStream();
        ExecutorService readers = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "wuwa-shell-output");
            thread.setDaemon(true);
            return thread;
        });
        CaptureBuffer stdoutCapture = new CaptureBuffer(completionMarker);
        CaptureBuffer stderrCapture = new CaptureBuffer(null);
        Future<Captured> stdoutFuture = readers.submit(
                (Callable<Captured>) () -> stdoutCapture.capture(stdoutStream));
        Future<Captured> stderrFuture = readers.submit(
                (Callable<Captured>) () -> stderrCapture.capture(stderrStream));

        try {
            try {
                if (stdin != null && stdin.length > 0) {
                    stdinStream.write(stdin);
                    stdinStream.flush();
                }
            } finally {
                stdinStream.close();
            }

            int exitCode;
            Captured stdout;
            Captured stderr;
            if (process instanceof ShizukuRemoteProcess && completionMarker != null) {
                // A few Android 16/Shizuku combinations deliver command output but never
                // finish waitFor() or pipe EOF. Return as soon as the unique completion marker
                // arrives; this keeps the compatibility path fast and avoids filesystem polling.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
                stdout = awaitCapture(stdoutFuture, deadline, timeoutSeconds);
                try {
                    stderr = stderrFuture.get(500, TimeUnit.MILLISECONDS);
                } catch (TimeoutException ignored) {
                    stderr = stderrCapture.snapshot();
                }
                exitCode = 0;
            } else {
                if (!waitForExit(process, timeoutSeconds, TimeUnit.SECONDS)) {
                    destroyQuietly(process);
                    if (!(process instanceof ShizukuRemoteProcess)) {
                        waitForExit(process, 2, TimeUnit.SECONDS);
                    }
                    throw timeout(timeoutSeconds);
                }
                exitCode = process.exitValue();
                stdout = stdoutFuture.get(3, TimeUnit.SECONDS);
                stderr = stderrFuture.get(3, TimeUnit.SECONDS);
            }
            if (stdout.truncated || stderr.truncated) {
                throw new IOException("Shell 命令输出超过安全限制");
            }
            return new ShellResult(exitCode, stdout.text, stderr.text);
        } finally {
            if (!(process instanceof ShizukuRemoteProcess) && !hasExited(process)) {
                destroyQuietly(process);
            }
            stdoutFuture.cancel(true);
            stderrFuture.cancel(true);
            readers.shutdownNow();
            closeQuietly(stdoutStream);
            closeQuietly(stderrStream);
            closeQuietly(stdinStream);
        }
    }

    private static Captured awaitCapture(
            Future<Captured> future, long deadlineNanos, int timeoutSeconds) throws Exception {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0L) throw timeout(timeoutSeconds);
        try {
            return future.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException error) {
            throw timeout(timeoutSeconds);
        }
    }

    private static TimeoutException timeout(int timeoutSeconds) {
        return new TimeoutException("Shell 命令执行超时（" + timeoutSeconds + " 秒）");
    }

    private static void destroyQuietly(Process process) {
        try {
            process.destroy();
        } catch (RuntimeException ignored) {
            // Best effort. ShizukuRemoteProcess.destroy can itself block on affected builds,
            // so callers intentionally avoid it for that process type.
        }
    }

    /** Process timed waiting APIs are unavailable on Android 7.x (API 24-25). */
    private static boolean waitForExit(Process process, long duration, TimeUnit unit)
            throws InterruptedException {
        long timeoutNanos = unit.toNanos(duration);
        long deadline = System.nanoTime() + timeoutNanos;
        while (!hasExited(process)) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) return false;
            long sleepMillis = Math.min(50L, Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remaining)));
            Thread.sleep(sleepMillis);
        }
        return true;
    }

    private static boolean hasExited(Process process) {
        try {
            process.exitValue();
            return true;
        } catch (IllegalThreadStateException ignored) {
            return false;
        }
    }

    private static final class CaptureBuffer {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream(8192);
        private final byte[] marker;
        private long total;
        private boolean truncated;

        CaptureBuffer(String marker) {
            this.marker = marker == null ? null : marker.getBytes(StandardCharsets.UTF_8);
        }

        Captured capture(InputStream stream) throws IOException {
            byte[] buffer = new byte[8192];
            while (true) {
                int count = stream.read(buffer);
                if (count < 0) break;
                if (count == 0) continue;
                synchronized (this) {
                    int remaining = Math.max(0, MAX_OUTPUT_BYTES - output.size());
                    if (remaining > 0) output.write(buffer, 0, Math.min(count, remaining));
                    total += count;
                    if (total > MAX_OUTPUT_BYTES) truncated = true;
                    if (marker != null && contains(output.toByteArray(), marker)) {
                        return snapshotLocked();
                    }
                }
            }
            return snapshot();
        }

        synchronized Captured snapshot() {
            return snapshotLocked();
        }

        private Captured snapshotLocked() {
            return new Captured(new String(output.toByteArray(), StandardCharsets.UTF_8), truncated);
        }

        private static boolean contains(byte[] value, byte[] pattern) {
            if (pattern.length == 0 || value.length < pattern.length) return false;
            int limit = value.length - pattern.length;
            for (int start = 0; start <= limit; start++) {
                int offset = 0;
                while (offset < pattern.length && value[start + offset] == pattern[offset]) {
                    offset++;
                }
                if (offset == pattern.length) return true;
            }
            return false;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Best-effort cleanup.
        }
    }

    private static final class Captured {
        final String text;
        final boolean truncated;

        Captured(String text, boolean truncated) {
            this.text = text;
            this.truncated = truncated;
        }
    }
}

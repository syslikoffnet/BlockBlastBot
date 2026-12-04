package com.bbbot.autoplayer.util;

import android.util.Log;
import java.io.*;

public class RootShell {
    private static final String TAG = "RootShell";
    private static Process suProcess;
    private static DataOutputStream suOut;
    private static boolean initialized = false;

    public static boolean checkRoot() {
        try {
            Process p = Runtime.getRuntime().exec("su -c id");
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = r.readLine();
            p.waitFor();
            r.close();
            boolean ok = line != null && line.contains("uid=0");
            Log.i(TAG, "Root check: " + ok + " (" + line + ")");
            return ok;
        } catch (Exception e) {
            Log.e(TAG, "Root check failed", e);
            return false;
        }
    }

    public static synchronized boolean init() {
        if (initialized) return true;
        try {
            suProcess = Runtime.getRuntime().exec("su");
            suOut = new DataOutputStream(suProcess.getOutputStream());
            initialized = true;
            Log.i(TAG, "SU shell initialized");
            return true;
        } catch (Exception e) {
            Log.e(TAG, "SU init failed", e);
            return false;
        }
    }

    public static synchronized void exec(String cmd) {
        try {
            if (!initialized) init();
            if (suOut == null) throw new IllegalStateException("su stream unavailable");
            suOut.writeBytes(cmd + "\n");
            suOut.flush();
            Log.d(TAG, "exec: " + cmd);
        } catch (Exception e) {
            Log.e(TAG, "exec failed: " + cmd, e);
            initialized = false;
            init();
            try {
                if (suOut != null) {
                    suOut.writeBytes(cmd + "\n");
                    suOut.flush();
                }
            } catch (Exception ex) {
                Log.e(TAG, "retry failed", ex);
            }
        }
    }

    /**
     * Runs a bounded root command while continuously draining its output.
     * Waiting before reading can deadlock dumpsys when the pipe buffer fills,
     * which previously turned a valid foreground game into an empty result.
     */
    public static String execForOutput(String command, int timeoutMs) {
        Process process = null;
        Thread drainer = null;
        final StringBuilder output = new StringBuilder();
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            final Process runningProcess = process;
            drainer = new Thread(() -> {
                try (java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(runningProcess.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        synchronized (output) {
                            if (output.length() < 262144) {
                                int remaining = 262144 - output.length();
                                output.append(line, 0, Math.min(line.length(), remaining)).append('\n');
                            }
                        }
                    }
                } catch (Exception error) {
                    Log.w(TAG, "Output drainer closed: " + command, error);
                }
            }, "RootOutputDrainer");
            drainer.setDaemon(true);
            drainer.start();

            boolean finished = process.waitFor(Math.max(500, timeoutMs),
                    java.util.concurrent.TimeUnit.MILLISECONDS);
            if (!finished) process.destroyForcibly();
            drainer.join(1000L);
            synchronized (output) {
                return output.toString();
            }
        } catch (Exception error) {
            Log.e(TAG, "execForOutput failed: " + command, error);
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            synchronized (output) {
                return output.toString();
            }
        } finally {
            if (process != null) process.destroy();
            if (drainer != null && drainer.isAlive()) drainer.interrupt();
        }
    }

    public static void tap(int x, int y) {
        exec("input tap " + x + " " + y);
    }

    public static void swipe(int x1, int y1, int x2, int y2, int ms) {
        exec("input touchscreen swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms);
    }

    /** Blocking variant: success means Android accepted and completed the input command. */
    public static boolean swipeBlocking(int x1, int y1, int x2, int y2, int ms) {
        Process process = null;
        try {
            String command = "input touchscreen swipe " + x1 + " " + y1 + " "
                    + x2 + " " + y2 + " " + Math.max(250, ms);
            process = Runtime.getRuntime().exec(new String[]{"su", "-c", command});
            int exitCode = process.waitFor();
            process.getInputStream().close();
            process.getErrorStream().close();
            process.getOutputStream().close();
            Log.d(TAG, "blocking swipe exit=" + exitCode + ": " + command);
            return exitCode == 0;
        } catch (Exception error) {
            Log.e(TAG, "Blocking swipe failed", error);
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null) process.destroy();
        }
    }

    public static void drag(int fx, int fy, int tx, int ty) {
        swipe(fx, fy, tx, ty, 350);
    }

    public static boolean screenshot(String path) {
        try {
            // Используем прямой exec для скорости
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c",
                    "rm -f " + path + "; screencap -p " + path + "; chmod 644 " + path});
            int exitCode = p.waitFor();
            p.getInputStream().close();
            p.getErrorStream().close();
            p.getOutputStream().close();
            boolean ok = exitCode == 0 && new File(path).exists() && new File(path).length() > 0;
            Log.d(TAG, "Screenshot: " + ok + " path=" + path);
            return ok;
        } catch (Exception e) {
            Log.e(TAG, "Screenshot failed", e);
            return false;
        }
    }

    public static void destroy() {
        try {
            if (suOut != null) {
                suOut.writeBytes("exit\n");
                suOut.flush();
                suOut.close();
            }
            if (suProcess != null) suProcess.destroy();
        } catch (Exception e) { }
        initialized = false;
    }
}
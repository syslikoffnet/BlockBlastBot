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
            suOut.writeBytes(cmd + "\n");
            suOut.flush();
            Log.d(TAG, "exec: " + cmd);
        } catch (Exception e) {
            Log.e(TAG, "exec failed: " + cmd, e);
            initialized = false;
            init();
            try {
                suOut.writeBytes(cmd + "\n");
                suOut.flush();
            } catch (Exception ex) {
                Log.e(TAG, "retry failed", ex);
            }
        }
    }

    public static void tap(int x, int y) {
        exec("input tap " + x + " " + y);
    }

    public static void swipe(int x1, int y1, int x2, int y2, int ms) {
        exec("input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms);
    }

    public static void drag(int fx, int fy, int tx, int ty) {
        swipe(fx, fy, tx, ty, 350);
    }

    public static boolean screenshot(String path) {
        try {
            // Используем прямой exec для скорости
            Process p = Runtime.getRuntime().exec("su -c screencap -p " + path);
            p.waitFor();
            boolean ok = new File(path).exists() && new File(path).length() > 0;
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
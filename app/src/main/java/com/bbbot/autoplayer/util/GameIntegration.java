package com.bbbot.autoplayer.util;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;

/** Integration and safety checks for the official Hungry Studio Android app. */
public final class GameIntegration {
    public static final String PACKAGE_NAME = "com.block.juggle";
    public static final String PLAY_STORE_URL =
            "https://play.google.com/store/apps/details?id=" + PACKAGE_NAME;

    private static final Object FOREGROUND_LOCK = new Object();
    private static volatile boolean accessibilityTrackingActive;
    private static volatile String accessibilityForegroundPackage = "";
    private static volatile long accessibilityObservedAt;
    private static volatile String lastForegroundDiagnostic = "Фокус ещё не проверялся";
    private static volatile ForegroundEvidence.Verdict cachedRootVerdict =
            ForegroundEvidence.Verdict.UNKNOWN;
    private static volatile long cachedRootAt;
    private static final long ROOT_CACHE_MS = 150L;

    private GameIntegration() {}

    public static boolean isInstalled(Context context) {
        return context.getPackageManager().getLaunchIntentForPackage(PACKAGE_NAME) != null;
    }

    /** Opens Block Blast, or its official Google Play page when it is not installed. */
    public static boolean launch(Context context) {
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(PACKAGE_NAME);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                return true;
            }
            Intent store = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + PACKAGE_NAME));
            store.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(store);
            } catch (Exception ignored) {
                Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse(PLAY_STORE_URL));
                web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(web);
            }
        } catch (Exception ignored) {
            return false;
        }
        return true;
    }

    public static boolean canDrawOverlay(Context context) {
        return android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M
                || Settings.canDrawOverlays(context);
    }

    /** Called by the Accessibility service when its all-package focus feed starts/stops. */
    public static void setAccessibilityTrackingActive(boolean active) {
        accessibilityTrackingActive = active;
        accessibilityForegroundPackage = "";
        accessibilityObservedAt = 0L;
        if (!active) lastForegroundDiagnostic = "Accessibility-наблюдение выключено";
    }

    /** Records only real window-state events; the non-focusable overlay does not generate them. */
    public static void noteAccessibilityForeground(CharSequence packageName) {
        if (!accessibilityTrackingActive || packageName == null) return;
        String normalized = packageName.toString().trim();
        if (normalized.isEmpty()) return;
        accessibilityForegroundPackage = normalized;
        accessibilityObservedAt = SystemClock.elapsedRealtime();
    }

    public static String getLastForegroundDiagnostic() {
        return lastForegroundDiagnostic;
    }

    public static ForegroundEvidence.Verdict getForegroundVerdict() {
        String observedPackage = accessibilityForegroundPackage;
        if (accessibilityTrackingActive && !TextUtils.isEmpty(observedPackage)) {
            boolean game = PACKAGE_NAME.equals(observedPackage)
                    || observedPackage.startsWith(PACKAGE_NAME + ":");
            long age = Math.max(0L, SystemClock.elapsedRealtime() - accessibilityObservedAt);
            lastForegroundDiagnostic = "Accessibility: " + observedPackage + " · " + age + " мс";
            if (game) return ForegroundEvidence.Verdict.GAME;

            // A few Unity/vendor builds omit the package on the event that returns
            // from a system/overlay window to the game. A fresh root focus record
            // may override a non-game event, but UNKNOWN never does.
            ForegroundEvidence.Verdict rootVerdict = probeForegroundWithRoot();
            return rootVerdict == ForegroundEvidence.Verdict.GAME
                    ? ForegroundEvidence.Verdict.GAME
                    : ForegroundEvidence.Verdict.OTHER_APP;
        }
        return probeForegroundWithRoot();
    }

    /**
     * The overlay is not focusable, so a positive Accessibility event or a
     * focused/resumed dumpsys record must still belong to the official package.
     */
    public static boolean isGameForeground() {
        return getForegroundVerdict() == ForegroundEvidence.Verdict.GAME;
    }

    private static ForegroundEvidence.Verdict probeForegroundWithRoot() {
        long now = SystemClock.elapsedRealtime();
        if (now - cachedRootAt <= ROOT_CACHE_MS
                && cachedRootVerdict != ForegroundEvidence.Verdict.UNKNOWN) {
            return cachedRootVerdict;
        }
        synchronized (FOREGROUND_LOCK) {
            now = SystemClock.elapsedRealtime();
            if (now - cachedRootAt <= ROOT_CACHE_MS
                    && cachedRootVerdict != ForegroundEvidence.Verdict.UNKNOWN) {
                return cachedRootVerdict;
            }

            // `dumpsys window windows` disappeared or became very slow on several
            // Android/vendor releases. `displays` is smaller and keeps current
            // focus near the beginning; output is parsed in Java, without relying
            // on a particular toybox grep implementation.
            String windowOutput = RootShell.execForOutput(
                    "dumpsys window displays 2>/dev/null", 3500);
            ForegroundEvidence.Verdict verdict =
                    ForegroundEvidence.parse(windowOutput, PACKAGE_NAME);
            String source = "window displays";

            if (verdict == ForegroundEvidence.Verdict.UNKNOWN) {
                String fallbackOutput = RootShell.execForOutput(
                        "dumpsys window windows 2>/dev/null | grep -m 4 -E "
                                + "'mCurrentFocus|mFocusedApp|FocusedWindow'; "
                                + "dumpsys input 2>/dev/null | grep -m 3 -E "
                                + "'FocusedApplication|FocusedWindow'; "
                                + "dumpsys activity activities 2>/dev/null | grep -m 4 -E "
                                + "'topResumedActivity|mResumedActivity|ResumedActivity'; "
                                + "dumpsys activity top 2>/dev/null | grep -m 1 -E '^ *ACTIVITY '",
                        4500);
                // The `ACTIVITY` fallback is known to be the top activity because
                // it comes from `dumpsys activity top`; prefix it for the pure parser.
                verdict = ForegroundEvidence.parse(
                        normalizeTopActivityFallback(fallbackOutput), PACKAGE_NAME);
                source = "input/activity fallback";
                windowOutput = fallbackOutput;
            }

            cachedRootVerdict = verdict;
            cachedRootAt = SystemClock.elapsedRealtime();
            lastForegroundDiagnostic = "Root " + source + ": " + verdict
                    + (TextUtils.isEmpty(windowOutput) ? " · пустой ответ"
                    : " · " + compactDiagnostic(windowOutput));
            return verdict;
        }
    }

    static String normalizeTopActivityFallback(String output) {
        if (output == null || output.isEmpty()) return output;
        StringBuilder normalized = new StringBuilder();
        for (String line : output.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("ACTIVITY ")) normalized.append("currentFocus=");
            normalized.append(line).append('\n');
        }
        return normalized.toString();
    }

    private static String compactDiagnostic(String output) {
        String compact = output.replaceAll("\\s+", " ").trim();
        return compact.length() <= 180 ? compact : compact.substring(0, 180) + "…";
    }
}

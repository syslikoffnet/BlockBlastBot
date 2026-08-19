package com.bbbot.autoplayer.util;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;

/** Integration and safety checks for the official Hungry Studio Android app. */
public final class GameIntegration {
    public static final String PACKAGE_NAME = "com.block.juggle";
    public static final String PLAY_STORE_URL =
            "https://play.google.com/store/apps/details?id=" + PACKAGE_NAME;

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

    /**
     * The overlay is not focusable, so the focused application should remain
     * Block Blast while the bot is allowed to capture or inject a gesture.
     */
    public static boolean isGameForeground() {
        String windows = RootShell.execForOutput(
                "dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp'; "
                        + "dumpsys activity activities | grep mResumedActivity", 3000);
        return !TextUtils.isEmpty(windows) && windows.contains(PACKAGE_NAME);
    }
}

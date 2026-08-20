#!/usr/bin/env sh
set -eu

MODE="${1:---static}"

./scripts/verify-gradle-9.sh --static
sha256sum -c SHA256SUMS >/dev/null

if grep -R -n -E 'GestureDescription\.GestureResultCallback|startActivityForResult\(|void onActivityResult\(|\.getDefaultDisplay\(\)|WindowManager\.LayoutParams\.TYPE_PHONE|vibrator\.vibrate\(ms\)' app/src/main/java; then
    echo 'Forbidden or deprecated Android API usage found' >&2
    exit 1
fi

grep -Fq 'AccessibilityService.GestureResultCallback' \
    app/src/main/java/com/bbbot/autoplayer/service/BotAccessibilityService.java || {
    echo 'Correct AccessibilityService gesture callback is missing' >&2
    exit 1
}
for focus_guard in \
    'GameIntegration.noteAccessibilityForeground(' \
    'info.packageNames = null'
do
    grep -Fq "$focus_guard" \
        app/src/main/java/com/bbbot/autoplayer/service/BotAccessibilityService.java || {
        echo "Accessibility foreground guard is missing: $focus_guard" >&2
        exit 1
    }
done
if grep -Fq 'android:packageNames=' app/src/main/res/xml/accessibility_config.xml; then
    echo 'Accessibility focus tracking is still restricted to the game package' >&2
    exit 1
fi
grep -Fq 'dumpsys window displays' \
    app/src/main/java/com/bbbot/autoplayer/util/GameIntegration.java || {
    echo 'Cross-version foreground root probe is missing' >&2
    exit 1
}
grep -Fq 'RootOutputDrainer' \
    app/src/main/java/com/bbbot/autoplayer/util/RootShell.java || {
    echo 'Root output is not drained concurrently' >&2
    exit 1
}
grep -Fq 'isOverlayAttached()' \
    app/src/main/java/com/bbbot/autoplayer/service/FloatingService.java || {
    echo 'Floating overlay attachment handshake is missing' >&2
    exit 1
}
grep -Fq 'ContextThemeWrapper' \
    app/src/main/java/com/bbbot/autoplayer/service/FloatingService.java || {
    echo 'Floating Material layout is not inflated with an explicit theme' >&2
    exit 1
}
for required_overlay_guard in \
    'collapseToSafeController(true)' \
    'OverlayPlacementPlanner.choose(' \
    'changePanelSize(int delta)' \
    'KEY_QUICK_DOCK_ENABLED' \
    'verifyGameForegroundAsync(' \
    'stopAutomationOnly()' \
    'View.INVISIBLE' \
    'WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE'
do
    grep -Fq "$required_overlay_guard" \
        app/src/main/java/com/bbbot/autoplayer/service/FloatingService.java || {
        echo "Non-obstructing overlay guard is missing: $required_overlay_guard" >&2
        exit 1
    }
done

if find app/src/main/java -type f -name '*.bak' | grep -q .; then
    echo 'Obsolete Java backup files found' >&2
    exit 1
fi

if [ "$MODE" = '--full' ]; then
    ./gradlew --stop
    ./gradlew --refresh-dependencies clean :app:verifyAndroidApiUsage testDebugUnitTest :app:assembleDebug
elif [ "$MODE" != '--static' ]; then
    echo 'Usage: ./scripts/verify-project.sh [--static|--full]' >&2
    exit 2
fi

echo "Project verification ${MODE}: PASS"

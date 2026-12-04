# Build audit

Last audit: 2026-08-20.

## Fixed failures

### Plugin repository timeout

The Android plugin is mapped directly to `com.android.tools.build:gradle:8.13.2` and resolved only from Google Maven / Maven Central. Gradle Plugin Portal is not part of the repository graph.

### Duplicate Kotlin classes

Kotlin `1.8.10` BOM aligns all runtime components. Legacy `kotlin-stdlib-jdk7` and `kotlin-stdlib-jdk8` requests are substituted with the merged `kotlin-stdlib:1.8.10` module. Variant-specific `verifyDebugKotlinRuntime` / `verifyReleaseKotlinRuntime` tasks inspect the resolved graph before duplicate-class checks and fail if a legacy module or another stdlib version reappears.

### Accessibility gesture compilation

`GestureResultCallback` is a nested class of `AccessibilityService`, not `GestureDescription`. The source now uses `AccessibilityService.GestureResultCallback`, matching Android API 24+ and the `dispatchGesture` signature.

### Deprecated Android calls

The gallery flows use Activity Result APIs. Legacy `startActivityForResult` / `onActivityResult`, `WindowManager.getDefaultDisplay`, `TYPE_PHONE`, and the old vibrator overload have been removed. Android 12+ obtains vibration through `VibratorManager`. A Gradle pre-build task rejects these patterns if they are reintroduced.

### Floating overlay startup

The service inflates Material controls through an explicit `ContextThemeWrapper`, verifies overlay permission, clamps persisted coordinates before `addView`, records the deepest startup exception, confirms `View.isAttachedToWindow()`, and only opens Block Blast after the main activity receives that confirmation. A failed overlay presents a retry/settings dialog instead of silently disappearing.

### Piece-shape diagnostics

One-dimensional candidates must now be fully contiguous, so a weakly lit cell cannot convert a real 5-cell line into a shape such as `1101`. Unknown disconnected candidates are confidence-capped, and every preview piece is independently scaled to fit its slot. The screenshot preview uses a calibrated board/tray crop while retaining the full frame on tap.

### Overlay obstructing the game

The full controller now has four persisted sizes from 210 dp to 326 dp. The minimum preset removes log/progress details while keeping start, pause, scan, calibration and close controls reachable; top-mounted minus/plus controls resize it immediately. An optional detached quick dock exposes start/pause, stop-automation, scan, calibration and menu actions without opening the full panel, and scales with the same preset.

Starting or resuming automation replaces the full menu with that quick dock or a tiny fallback bubble. A geometry-based planner evaluates the calibrated board and complete piece-tray rectangles at the current display scale, then chooses a visible edge position with minimum overlap and persists it. Opening the menu during an active run pauses the worker before expanding. For every capture and drag, the complete compact controller is independently hidden by view visibility, view/window alpha and `FLAG_NOT_TOUCHABLE`; the worker proceeds only if the `WindowManager` update reports success.

### False “game is not running” result

Foreground detection no longer depends on one `dumpsys window windows | grep` format. The Accessibility service receives only window-state events but does so across all packages, records the latest foreground package, and dynamically clears the previous game-only filter after an in-place update. If no usable event exists, a pure parser accepts current-focus formats from WindowManager, InputDispatcher and ActivityManager across Android versions. Root stdout/stderr is drained concurrently while the process runs, avoiding the pipe-buffer deadlock that previously returned an empty result. Start, scan and calibration perform this potentially slow fallback off the main thread and show an immediate progress state. A non-game package still fails closed, and the exact evidence source is included in the overlay log.

## Verification layers

- exact Gradle 9.0.0 URL and official checksums;
- exact AGP module repository routing;
- Kotlin BOM and legacy module substitutions;
- pre-build Android API ownership/deprecation guard;
- Java syntax parsing;
- AAPT2 resource compilation;
- XML and resource-ID consistency;
- JVM unit tests for vision, geometry, solver, move verification, safe overlay placement and cross-version foreground parsing;
- repository-wide `SHA256SUMS`;
- reproducible full-build command in `scripts/verify-project.sh --full`.

Run lightweight checks:

```bash
./scripts/verify-project.sh --static
```

Run the complete clean build:

```bash
./scripts/verify-project.sh --full
```

After changing any tracked file, regenerate `SHA256SUMS` before committing.

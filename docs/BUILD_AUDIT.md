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

The service now verifies overlay permission before inflation, clamps persisted coordinates before `addView`, records the exact startup error, confirms `View.isAttachedToWindow()`, and only opens Block Blast after the main activity receives that confirmation. A failed overlay presents a retry/settings dialog instead of silently disappearing.

## Verification layers

- exact Gradle 9.0.0 URL and official checksums;
- exact AGP module repository routing;
- Kotlin BOM and legacy module substitutions;
- pre-build Android API ownership/deprecation guard;
- Java syntax parsing;
- AAPT2 resource compilation;
- XML and resource-ID consistency;
- JVM unit tests for vision, geometry, solver and move verification;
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

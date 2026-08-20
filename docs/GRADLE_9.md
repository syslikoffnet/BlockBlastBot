# Exact Gradle 9.0.0 toolchain

This repository intentionally accepts **Gradle 9.0.0 only**.

## Pins

- Wrapper distribution: `gradle-9.0.0-bin.zip`
- Distribution SHA-256: `8fad3d78296ca518113f3d29016617c7f9367dc005f932bd9d93bf45ba46072b`
- Wrapper JAR SHA-256: `76805e32c009c0cf0dd5d206bddc9fb22ea42e84db904b764f3047de095493f3`
- Android Gradle Plugin: `8.13.2`
- Build JDK: `17`

The two hashes are the checksums published for the official Gradle 9.0.0 release.

## Enforcement

`settings.gradle` compares the running version with `9.0.0` before resolving plugins. A system Gradle installation with any lower, higher, RC, milestone, or nightly version fails immediately.

The root `wrapper` task is configured to regenerate the wrapper with the same exact version, binary distribution type, and SHA-256. `gradle-wrapper.properties` also verifies the downloaded archive.

Use:

```bash
./scripts/verify-gradle-9.sh
./gradlew --version
./gradlew clean testDebugUnitTest assembleDebug
```

For a checksum/property-only verification that does not download the distribution:

```bash
./scripts/verify-gradle-9.sh --static
```

Do not invoke a globally installed `gradle` executable.

AGP 9.x is intentionally not selected because that plugin line requires a Gradle version newer than the exact 9.0.0 requirement. AGP 8.13.2 keeps the project on the latest pre-9 Android plugin API line while the Gradle runtime remains pinned to 9.0.0.

## Plugin repositories

The project does not contact `plugins.gradle.org`. `settings.gradle` maps the `com.android.application` plugin directly to the exact module `com.android.tools.build:gradle:8.13.2`, then resolves it through `google()` and `mavenCentral()`. AGP dependencies such as Kotlin stdlib and Error Prone annotations are available from Maven Central, so a Plugin Portal timeout cannot disable the build classpath.

Gradle HTTP connection and socket timeouts are set to 120 seconds for slower networks.

## Kotlin runtime alignment

Although the application source is Java-only, AndroidX and Material components bring Kotlin runtime artifacts transitively. `app/build.gradle` imports the Kotlin `1.8.10` BOM and substitutes legacy `kotlin-stdlib-jdk7` / `kotlin-stdlib-jdk8` requests with the merged `kotlin-stdlib:1.8.10` module. This prevents old 1.6.x JARs and the merged 1.8.x JAR from contributing the same classes to DEX.

The Groovy Android DSL uses assignment syntax (`property = value`) to avoid the space-assignment deprecations reported by Gradle 9.

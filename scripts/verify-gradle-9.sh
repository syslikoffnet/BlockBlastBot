#!/usr/bin/env sh
set -eu

EXPECTED_VERSION='9.0.0'
EXPECTED_DISTRIBUTION_SHA='8fad3d78296ca518113f3d29016617c7f9367dc005f932bd9d93bf45ba46072b'
EXPECTED_WRAPPER_SHA='76805e32c009c0cf0dd5d206bddc9fb22ea42e84db904b764f3047de095493f3'
PROPERTIES='gradle/wrapper/gradle-wrapper.properties'
SETTINGS='settings.gradle'
APP_BUILD='app/build.gradle'
JAR='gradle/wrapper/gradle-wrapper.jar'

require_line() {
    if ! grep -Fqx "$1" "$PROPERTIES"; then
        echo "Gradle pin verification failed: missing '$1'" >&2
        exit 1
    fi
}

require_line "distributionUrl=https\\://services.gradle.org/distributions/gradle-${EXPECTED_VERSION}-bin.zip"
require_line "distributionSha256Sum=${EXPECTED_DISTRIBUTION_SHA}"

actual_wrapper_sha=$(sha256sum "$JAR" | awk '{print $1}')
if [ "$actual_wrapper_sha" != "$EXPECTED_WRAPPER_SHA" ]; then
    echo "Gradle wrapper JAR checksum mismatch: $actual_wrapper_sha" >&2
    exit 1
fi

if grep -Eq '^[[:space:]]*gradlePluginPortal\(\)' "$SETTINGS"; then
    echo "Plugin Portal must stay disabled; AGP is resolved from Google Maven." >&2
    exit 1
fi
if ! grep -Fq "useModule('com.android.tools.build:gradle:8.13.2')" "$SETTINGS"; then
    echo "Exact AGP module routing is missing from settings.gradle" >&2
    exit 1
fi
if ! grep -Fq 'org.jetbrains.kotlin:kotlin-bom:' "$APP_BUILD"; then
    echo "Kotlin BOM alignment is missing from app/build.gradle" >&2
    exit 1
fi
if ! grep -Fq "substitute module('org.jetbrains.kotlin:kotlin-stdlib-jdk7')" "$APP_BUILD" \
        || ! grep -Fq "substitute module('org.jetbrains.kotlin:kotlin-stdlib-jdk8')" "$APP_BUILD"; then
    echo "Legacy Kotlin stdlib substitution is missing from app/build.gradle" >&2
    exit 1
fi

if [ "${1:-}" != '--static' ]; then
    version_output=$(./gradlew --version)
    echo "$version_output" | grep -Fq "Gradle ${EXPECTED_VERSION}" || {
        echo "Running Gradle is not exactly ${EXPECTED_VERSION}" >&2
        exit 1
    }
fi

echo "Gradle ${EXPECTED_VERSION} pin verified"

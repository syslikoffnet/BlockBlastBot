#!/usr/bin/env bash
# Photometric/geometric invariance sweep over the corpus (see PerturbDebug).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
H="$ROOT/harness"
TOOLS="${BBB_TOOLS:-$HOME/toolchain}"
J="${BBB_JAVA:-$HOME/jdks/jdk4py/java-runtime/bin/java}"
OUT="$H/out"
CORPUS="${BBB_CORPUS:-$HOME/corpus}"

mkdir -p "$OUT"
"$J" -cp "$TOOLS/classes" com.sun.tools.javac.Main -nowarn -encoding UTF-8 -d "$OUT" \
  -sourcepath "$ROOT/app/src/main/java:$H/stubs" "$H/debug/PerturbDebug.java"

exec "$J" -Dfile.encoding=UTF-8 -cp "$OUT" PerturbDebug "$CORPUS"/*.jpg

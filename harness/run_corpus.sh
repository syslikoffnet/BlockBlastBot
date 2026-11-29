#!/usr/bin/env bash
# Runs the ScreenAnalyzer over every extracted corpus screenshot and writes
# the analysis report (board grids, piece shapes, SUMMARY lines).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
H="$ROOT/harness"
TOOLS="${BBB_TOOLS:-$HOME/toolchain}"
J="${BBB_JAVA:-$HOME/jdks/jdk4py/java-runtime/bin/java}"
OUT="$H/out"
CORPUS="${BBB_CORPUS:-$HOME/corpus}"
REPORT="${BBB_REPORT:-$HOME/corpus_report.txt}"

mkdir -p "$OUT"
"$J" -cp "$TOOLS/classes" com.sun.tools.javac.Main -nowarn -encoding UTF-8 -d "$OUT" \
  -sourcepath "$ROOT/app/src/main/java:$H/stubs" "$H/debug/CorpusDebug.java"

exec "$J" -Dfile.encoding=UTF-8 -cp "$OUT" CorpusDebug \
  "$CORPUS"/*.jpg > "$REPORT"

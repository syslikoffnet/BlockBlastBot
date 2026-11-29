#!/usr/bin/env bash
# Offline unit-test harness (no gradle): compiles app sources + tests against
# minimal android stubs and a junit shim, then runs every @Test method.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
H="$ROOT/harness"
TOOLS="${BBB_TOOLS:-$HOME/toolchain}"
J="${BBB_JAVA:-$HOME/jdks/jdk4py/java-runtime/bin/java}"
OUT="$H/out"

rm -rf "$OUT"
mkdir -p "$OUT"

"$J" -cp "$TOOLS/classes" com.sun.tools.javac.Main -nowarn -encoding UTF-8 -d "$OUT" \
  -sourcepath "$ROOT/app/src/main/java:$ROOT/app/src/test/java:$H/junit-shim:$H/stubs" \
  $(find "$ROOT/app/src/test/java" -name '*.java') "$H/MiniRunner.java"

cp -r "$ROOT/app/src/test/resources/." "$OUT/"

"$J" -Dfile.encoding=UTF-8 -cp "$OUT" MiniRunner \
  com.bbbot.autoplayer.core.VisionCoreTest \
  com.bbbot.autoplayer.core.GameSolverTest \
  com.bbbot.autoplayer.core.MoveVerifierTest \
  com.bbbot.autoplayer.core.CalibrationDataTest \
  com.bbbot.autoplayer.core.PieceDetectionStressTest \
  com.bbbot.autoplayer.core.RealBoardRegressionTest \
  com.bbbot.autoplayer.util.ForegroundEvidenceTest \
  com.bbbot.autoplayer.util.OverlayPlacementPlannerTest

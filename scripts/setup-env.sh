#!/usr/bin/env bash
# Recreates the offline toolchain outside the repository after a sandbox reset:
#   ~/jdks        jdk4py JRE17 (runs javac + harness)
#   ~/toolchain   jdk.compiler classes extracted from a committed JDK jmod
#   ~/pylibs      Pillow for the pixel verifier
#   ~/corpus      the14 screenshots, extracted from origin/master
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JMOD_SRC="lehengzhangJacob/Linux_kernel_safety_tool"
JMOD_PATH="tools/jdk-17.0.2/jmods/jdk.compiler.jmod"

echo "== pip packages (jdk4py17.0.2.1, pillow)"
pip install --quiet --upgrade --target "$HOME/pylibs" pillow
pip install --quiet --upgrade --target "$HOME/jdks" jdk4py==17.0.2.1

echo "== javac: fetching jdk.compiler.jmod"
mkdir -p "$HOME/toolchain"
if [ ! -f "$HOME/toolchain/jdk.compiler.jmod" ]; then
  curl -sL -H "Accept: application/vnd.github.raw" \
    "https://api.github.com/repos/$JMOD_SRC/contents/$JMOD_PATH" \
    -o "$HOME/toolchain/jdk.compiler.jmod"
fi
python3 - <<'PY'
import os, zipfile
home = os.path.expanduser("~")
dest = os.path.join(home, "toolchain", "classes")
jmod = os.path.join(home, "toolchain", "jdk.compiler.jmod")
marker = os.path.join(dest, "com", "sun", "tools", "javac", "Main.class")
if not os.path.exists(marker):
    os.makedirs(dest, exist_ok=True)
    with zipfile.ZipFile(jmod) as z:
        for name in z.namelist():
            if not name.startswith("classes/"):
                continue
            rel = name[len("classes/"):]
            if not rel:
                continue
            out = os.path.join(dest, rel)
            if name.endswith("/"):
                os.makedirs(out, exist_ok=True)
                continue
            os.makedirs(os.path.dirname(out), exist_ok=True)
            with z.open(src := name) as s, open(out, "wb") as d:
                d.write(s.read())
    print("extracted jdk.compiler classes")
else:
    print("jdk.compiler classes present")
PY

"$HOME/jdks/jdk4py/java-runtime/bin/java" -cp "$HOME/toolchain/classes" \
  com.sun.tools.javac.Main -version

echo "== corpus from origin/master"
mkdir -p "$HOME/corpus"
git -C "$ROOT" fetch origin --quiet
count=$(find "$HOME/corpus" -name '*.jpg' | wc -l)
if [ "$count" -lt 14 ]; then
  for f in $(git -C "$ROOT" ls-tree -r --name-only origin/master | grep '\.jpg$'); do
    git -C "$ROOT" show "origin/master:$f" > "$HOME/corpus/$(basename "$f")"
  done
fi
find "$HOME/corpus" -name '*.jpg' | wc -l

echo "== env ready"

#!/usr/bin/env bash
# Show what the existing ninja graph would rebuild for systemimage/systemextimage.
set -euo pipefail
TREE=${TREE:-/hibreak-port/tree}
OUT_DIR=${OUT_DIR:-$TREE/out}
JDK=${JDK:-$TREE/prebuilts/jdk/jdk21/linux-x86}
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH" OUT_DIR
cd "$TREE"
prebuilts/build-tools/linux-x86/bin/ninja \
    -f out/combined-lineage_hibreak.ninja -n systemimage systemextimage

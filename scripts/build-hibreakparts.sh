#!/usr/bin/env bash
# Build HiBreakParts.apk with the tree's prebuilt JDK.
set -euo pipefail
TREE=${TREE:-/hibreak-port/tree}
OUT_DIR=${OUT_DIR:-$TREE/out}
JDK=${JDK:-$TREE/prebuilts/jdk/jdk21/linux-x86}
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH" OUT_DIR
cd "$TREE"
prebuilts/build-tools/linux-x86/bin/ninja -f out/combined-lineage_hibreak.ninja \
    -j"${JOBS:-8}" out/target/product/hibreak/system_ext/priv-app/HiBreakParts/HiBreakParts.apk
ls -l "$OUT_DIR/target/product/hibreak/system_ext/priv-app/HiBreakParts/HiBreakParts.apk"

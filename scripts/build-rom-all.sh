#!/usr/bin/env bash
# Build the LineageOS system and system_ext images from an existing build tree.
# Set TREE to the LineageOS source tree (default: /hibreak-port/tree).
set -euo pipefail
TREE=${TREE:-/hibreak-port/tree}
OUT_DIR=${OUT_DIR:-$TREE/out}
JDK=${JDK:-$TREE/prebuilts/jdk/jdk21/linux-x86}
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH" OUT_DIR
cd "$TREE"
prebuilts/build-tools/linux-x86/bin/ninja -f out/combined-lineage_hibreak.ninja \
    -j"${JOBS:-8}" systemimage systemextimage
ls -l "$OUT_DIR/target/product/hibreak/system.img" \
      "$OUT_DIR/target/product/hibreak/system_ext.img"

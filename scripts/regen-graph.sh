#!/usr/bin/env bash
# Regenerate the Soong + Kati ninja graph from the synced tree.
# Needs lots of RAM/swap (Soong analysis peaks above 20 GB).
set -euo pipefail
TREE=${TREE:-/hibreak-port/tree}
OUT_DIR=${OUT_DIR:-$TREE/out}
JDK=${JDK:-$TREE/prebuilts/jdk/jdk21/linux-x86}
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH" OUT_DIR
cd "$TREE"
source build/envsetup.sh >/dev/null
lunch lineage_hibreak-bp4a-userdebug
m nothing
echo REGEN_DONE

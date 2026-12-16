#!/bin/bash
# Sync the touch sepolicy from the repo copy into the build tree.
set -e
SRC=/mnt/d/AI_Development/Hibreak_Android16/build/lineageos-hibreak/device/bigme/hibreak/sepolicy/private
DST=/hibreak-port/tree/device/bigme/hibreak/sepolicy/private
cp "$SRC/xrz.te" "$DST/xrz.te"
cp "$SRC/genfs_contexts" "$DST/genfs_contexts"
rm -f "$DST/touch.te"
diff -q "$SRC/xrz.te" "$DST/xrz.te"
echo synced

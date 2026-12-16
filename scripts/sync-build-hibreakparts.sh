#!/bin/bash
# Sync the HiBreakParts sources from the repo copy into the build tree, then build the APK.
set -e
SRC=/mnt/d/AI_Development/Hibreak_Android16/build/lineageos-hibreak/device/bigme/hibreak/apps/HiBreakParts
DST=/hibreak-port/tree/device/bigme/hibreak/apps/HiBreakParts
cp "$SRC"/src/org/lineageos/hibreak/parts/*.java "$DST"/src/org/lineageos/hibreak/parts/
cp "$SRC"/res/values/strings.xml "$DST"/res/values/strings.xml
echo synced
exec bash /mnt/d/AI_Development/Hibreak_Android16/build/lineageos-hibreak/build-hibreakparts.sh

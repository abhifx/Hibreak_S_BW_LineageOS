#!/usr/bin/env bash
# Sync this repo's device tree into the build tree.
# Usage: TREE=/hibreak-port/tree scripts/sync-device-tree.sh
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
TREE=${TREE:-/hibreak-port/tree}
SRC="$HERE/../device/bigme/hibreak"
DST="$TREE/device/bigme/hibreak"
if command -v rsync >/dev/null; then
  rsync -a --delete "$SRC/" "$DST/"
else
  rm -rf "$DST"
  mkdir -p "$DST"
  cp -a "$SRC/." "$DST/"
fi
echo "synced $(find "$DST" -type f | wc -l) files"

#!/usr/bin/env bash
# Apply the cleanly-applying upstream HiBreak Pro frameworks/base patches.
# Usage: TREE=/path/to/lineage-source scripts/apply-hbp-base.sh
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
TREE=${TREE:-/hibreak-port/tree}
DIR="$HERE/../patches/hbp/base"
cd "$TREE/frameworks/base"
for n in 0028 0029 0031 0037; do
  p=$(ls "$DIR"/"$n"-*.patch)
  echo "== $(basename "$p")"
  patch -p1 --forward --no-backup-if-mismatch < "$p" | \
    grep -E "patching file|Hunk|FAILED|previously" | head -12 || true
done

#!/usr/bin/env bash
# Apply the upstream HiBreak Pro frameworks/native patch series, in order.
# Usage: TREE=/path/to/lineage-source scripts/apply-hbp-native.sh
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
TREE=${TREE:-/hibreak-port/tree}
DIR="$HERE/../patches/hbp/native"
cd "$TREE/frameworks/native"

ok=0
fail=0
for p in "$DIR"/*.patch; do
  name=$(basename "$p")
  if git apply --whitespace=nowarn "$p" 2>/tmp/apply.err; then
    git -c user.name=hbp -c user.email=hbp@localhost commit -qam "$name" --allow-empty
    printf 'OK   %s\n' "$name"
    ok=$((ok+1))
  else
    printf 'FAIL %s\n' "$name"
    sed -n '1,12p' /tmp/apply.err
    fail=$((fail+1))
    break
  fi
done
printf 'applied=%d failed=%d\n' "$ok" "$fail"
[ "$fail" -eq 0 ]

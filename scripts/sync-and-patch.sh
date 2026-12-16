#!/usr/bin/env bash
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
TREE=${TREE:-/hibreak-port/tree}
PATCHES=${PATCHES:-$HERE/../third_party/lineageos-gsi-hbpc}
MANIFEST_SRC=${MANIFEST_SRC:-$HERE/../manifests/manifest-snapshot.xml}
BASE_MANIFEST=9776e518de506f610218c4caa6c1fddff46873af

mkdir -p "$TREE"
cd "$TREE"

if [ -d .repo ]; then
  current=$(git -C .repo/manifests rev-parse HEAD)
  if [ "$current" != "$BASE_MANIFEST" ]; then
    echo "Refusing to reuse tree: base manifest is $current, expected $BASE_MANIFEST" >&2
    exit 1
  fi
else
  repo init -u https://github.com/LineageOS/android.git \
    -b "$BASE_MANIFEST" --manifest-upstream-branch=lineage-23.2 \
    --depth=1 --git-lfs --no-clone-bundle
fi

mkdir -p .repo/local_manifests
python3 - "$MANIFEST_SRC" .repo/local_manifests/lineage-23.2-pinned.xml <<'PY'
from pathlib import Path
import sys
src = Path(sys.argv[1]).read_text()
for path in ('vendor/gapps', 'vendor/a9_services'):
    src = '\n'.join(line for line in src.splitlines()
                    if f'<project path="{path}"' not in line) + '\n'
lines = []
for line in src.splitlines():
    if ('<project ' in line or '<extend-project ' in line) and 'clone-depth=' not in line:
        line = line.replace('/>', 'clone-depth="1"/>')
    lines.append(line)
Path(sys.argv[2]).write_text('\n'.join(lines) + '\n')
PY

repo manifest -o .repo/hibreak-los23-manifest.xml

git config --global user.name "HiBreak Local Build"
git config --global user.email "hibreak-local@example.invalid"

repo sync --force-sync --optimized-fetch --no-tags --no-clone-bundle \
  --prune -j"${SYNC_JOBS:-1}" --fail-fast --retry-fetches=3

python3 "$PATCHES/hbpc/build-hibreak.py" apply \
  --tree "$TREE" --upstream-only

repo manifest -r -o "$TREE/.repo/hibreak-los23-resolved-manifest.xml"
echo "LINEAGE_SYNC_AND_PATCH_OK"

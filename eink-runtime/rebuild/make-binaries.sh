#!/usr/bin/env bash
# Build the three patched binaries from stock files, e.g.:
#   ./make-binaries.sh /path/to/stock-dir [out-dir]
# stock-dir must contain:
#   hwcomposer.mt6765.so   (stock vendor binary, sha256 51827cc3...)
#   libimage_process.so    (stock vendor binary, sha256 f9f133aa...)
#   surfaceflinger         (stock LineageOS 23.2 binary, sha256 070a5bc9...)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
stock=${1:?usage: make-binaries.sh STOCK_DIR [OUT_DIR]}
out=${2:-$here/../hwc-fs16-persist}
mkdir -p "$out"
python3 "$here/rebuild-hwcomposer.py" "$stock/hwcomposer.mt6765.so" "$out/hwcomposer.mt6765.fs16.so"
python3 "$here/rebuild-libimage_process.py" "$stock/libimage_process.so" "$out/libimage_process.coldither.so"
python3 "$here/rebuild-surfaceflinger.py" "$stock/surfaceflinger" "$out/surfaceflinger.fs16.bin"

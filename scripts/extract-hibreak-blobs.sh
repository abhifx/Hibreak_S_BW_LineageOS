#!/usr/bin/env bash
#
# Build vendor/bigme/hibreak from the 2026-12-08 BROM dump of the Bigme HiBreak
# (original, MT6765): the prebuilt kernel, dtb table, dtbo and stock vendor
# image, plus the AVB test key that this bootloader already accepts.
#
# Nothing is written outside --out (default: ./vendor/bigme/hibreak, i.e. run it
# from the root of the LineageOS tree).  The 12 GiB super.bin is read in place,
# never copied.
#
# Usage:
#   tools/extract-hibreak-blobs.sh                     # dump at /mnt/d/hibreak-brom-20261208
#   tools/extract-hibreak-blobs.sh --dump /path/to/dump --out vendor/bigme/hibreak
#   tools/extract-hibreak-blobs.sh --verify            # re-check an existing output
#
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DUMP="${HIBREAK_DUMP:-/mnt/d/hibreak-brom-20261208}"
OUT=""
VERIFY=0

while [ $# -gt 0 ]; do
    case "$1" in
        --dump) DUMP="$2"; shift 2 ;;
        --out)  OUT="$2"; shift 2 ;;
        --verify) VERIFY=1; shift ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) echo "unknown argument: $1" >&2; exit 2 ;;
    esac
done

OUT="${OUT:-vendor/bigme/hibreak}"
PRE="$OUT/prebuilt"
KEYDIR="$OUT/keys"

die() { echo "ERROR: $*" >&2; exit 1; }
need() { [ -e "$1" ] || die "missing $1 (dump dir: $DUMP)"; }

need "$DUMP/boot_a.bin"
need "$DUMP/dtbo_a.bin"
need "$DUMP/super.bin"

if [ "$VERIFY" -eq 1 ]; then
    [ -f "$PRE/SHA256SUMS" ] || die "$PRE/SHA256SUMS not found; run without --verify first"
    ( cd "$PRE" && sha256sum -c SHA256SUMS )
    ls -l "$KEYDIR"
    exit 0
fi

mkdir -p "$PRE" "$KEYDIR"

# ---------------------------------------------------------------------------
# boot_a.bin -> kernel + dtb table
# ---------------------------------------------------------------------------
echo "== parsing $DUMP/boot_a.bin"
read -r KOFF KTLEN ROFF RTLEN DOFF DTLEN PAGE HV < <(python3 - "$DUMP/boot_a.bin" <<'PY'
import struct, sys
d = open(sys.argv[1], "rb").read(4096)
if d[:8] != b"ANDROID!":
    sys.exit("boot_a.bin is not an Android boot image")
ks, _, rs, _, _, _ = struct.unpack_from("<6I", d, 8)
page, = struct.unpack_from("<I", d, 36)
hv, = struct.unpack_from("<I", d, 40)
ds, = struct.unpack_from("<I", d, 1648)
assert hv == 2, "expected boot header v2, got %d" % hv
p = lambda n: (n + page - 1) // page * page
ko = page
ro = ko + p(ks)
do = ro + p(rs)
print(ko, ks, ro, rs, do, ds, page, hv)
PY
)
echo "   header v$HV page=$PAGE kernel=$KOFF+$KTLEN ramdisk=$ROFF+$RTLEN dtb=$DOFF+$DTLEN"

python3 - "$DUMP/boot_a.bin" "$PRE/kernel" "$PRE/dtb.img" "$KOFF" "$KTLEN" "$DOFF" "$DTLEN" <<'PY'
import sys
src, kout, dout, koff, klen, doff, dlen = sys.argv[1:]
b = open(src, "rb").read()
koff, klen, doff, dlen = int(koff), int(klen), int(doff), int(dlen)
kern = b[koff:koff + klen]
if kern[:2] != b"\x1f\x8b":
    sys.exit("kernel section is not gzip (magic %r)" % kern[:2])
dtb = b[doff:doff + dlen]
if dtb[:4] != bytes.fromhex("d7b7ab1e"):
    sys.exit("dtb section is not a DT table (magic %s)" % dtb[:4].hex())
open(kout, "wb").write(kern)
open(dout, "wb").write(dtb)
print("   wrote %s (%d B, gzip) and %s (%d B, DT table)" % (kout, len(kern), dout, len(dtb)))
PY

cp -f "$DUMP/dtbo_a.bin" "$PRE/dtbo.img"
echo "== dtbo.img from dtbo_a.bin"

# build/make only has BOARD_PREBUILT_DTBIMAGE_DIR: it cats every *.dtb in that
# directory into $(PRODUCT_OUT)/dtb.img and passes it to mkbootimg --dtb.  The
# DT table from boot_a.bin is a single blob, so ship it as one .dtb file;
# `cat` of one file is byte-identical to the original table.
mkdir -p "$PRE/dtb"
cp -f "$PRE/dtb.img" "$PRE/dtb/mt6765.dtb"
echo "== dtb/mt6765.dtb (for BOARD_PREBUILT_DTBIMAGE_DIR)"

# ---------------------------------------------------------------------------
# super.bin -> vendor.img (logical partition vendor_a)
# ---------------------------------------------------------------------------
echo "== extracting vendor_a from $DUMP/super.bin"
python3 "$REPO_ROOT/tools/lpdump.py" "$DUMP/super.bin" --extract "vendor_a=$PRE/vendor.img" >/dev/null
python3 - "$PRE/vendor.img" <<'PY'
import sys
f = open(sys.argv[1], "rb")
f.seek(0x438)
magic = f.read(2)
if magic != b"\x53\xef":
    sys.exit("vendor.img has no ext4 superblock at 0x438 (got %s)" % magic.hex())
print("   vendor.img is ext4, %d B" % __import__("os").path.getsize(sys.argv[1]))
PY

# ---------------------------------------------------------------------------
# AVB key: the AOSP testkey this unit already boots (RSA-2048, cdbb77..)
# ---------------------------------------------------------------------------
SRC_KEY="$REPO_ROOT/gsi/avb-testkey_rsa2048.pem"
[ -f "$SRC_KEY" ] || die "missing $SRC_KEY"
cp -f "$SRC_KEY" "$KEYDIR/avb_testkey_rsa2048.pem"
echo "== keys/avb_testkey_rsa2048.pem"

# Sanity: the SPKI hash of that key must be the one the bootloader trusts.
if [ -f "$REPO_ROOT/gsi/avbtool.py" ]; then
    PUB="$(mktemp)"
    python3 "$REPO_ROOT/gsi/avbtool.py" extract_public_key \
        --key "$KEYDIR/avb_testkey_rsa2048.pem" --output "$PUB" >/dev/null
    HASH="$(python3 - "$PUB" <<'PY'
import hashlib, sys
# The AVB key id this bootloader logs and that tools/resign-gsi.sh checks is the
# SHA-1 of the encoded AvbRSAPublicKey (key_num_bits|n0inv|n|rr), not of the PEM.
d = open(sys.argv[1], "rb").read()
print(hashlib.sha1(d).hexdigest())
PY
)"
    rm -f "$PUB"
    echo "   avb pubkey sha1: $HASH"
    case "$HASH" in
        cdbb77177f731920bbe0a0f94f84d9038ae0617d)
            echo "   matches the key this LK boots (cdbb77..)" ;;
        *) echo "   WARNING: pubkey is not the one this bootloader trusted before" ;;
    esac
fi

# ---------------------------------------------------------------------------
# checksums
# ---------------------------------------------------------------------------
( cd "$PRE" && sha256sum kernel dtb.img dtb/mt6765.dtb dtbo.img vendor.img > SHA256SUMS )
echo
echo "== done"
cat "$PRE/SHA256SUMS"

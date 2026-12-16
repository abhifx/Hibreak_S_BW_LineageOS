#!/usr/bin/env bash
# Restore the HiBreak to stock from a verified BROM dump directory.
#
# Writes every partition in the dump back over MediaTek BROM/DA, then powers
# the phone off. This is the recovery path when an unlocked-bootloader
# experiment (GSU/GSI/custom ROM) goes wrong.
#
#   tools/restore-stock-full.sh --verify /mnt/c/hibreak-brom-20261208
#   tools/restore-stock-full.sh --plan   /mnt/c/hibreak-brom-20261208
#   tools/restore-stock-full.sh          /mnt/c/hibreak-brom-20261208
#
# Options:
#   --no-userdata   skip wiping userdata & md_udc (keep existing /data)
#   --no-super      skip super (ONLY safe if super already holds stock!)
#   --no-seccfg     keep bootloader unlocked; sets ota-pass=1 in para so LK
#                   auto-clears any stale dm_verity_state=1 (eio) on first boot
#   --verify        checksums only, touches nothing
#   --plan          print partition write/erase plan, touches nothing
#
# Notes:
#   * Stock is on slot _b; both slots are in the dump.
#   * `seccfg` restores the locked state, `vbmeta*` restore verified boot.
#   * `para` is written with its 64-byte misc command cleared (the dump's own
#     copy carries `bootonce-bootloader`).
#   * Because `userdata.bin` is not in the dump, returning from LineageOS/GSI
#     wipes `userdata` + `md_udc` (unless `--no-userdata` is passed) so stock
#     `fstab.mt6765` (`formattable`) formats both cleanly on first boot.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MTK="$ROOT/mtkclient/mtk.py"
. "$ROOT/tools/mtk-python.sh"
PY="${MTK_PY:-$(mtk_python "$ROOT")}"

say() { printf '\n=== %s\n' "$*"; }
note() { printf '    %s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

MODE=write
SKIP=""
DIR=""
for a in "$@"; do
    case "$a" in
        --verify) MODE=verify ;;
        --plan) MODE=plan ;;
        --no-userdata) SKIP="$SKIP,userdata" ;;
        --no-super) SKIP="$SKIP,super" ;;
        --no-seccfg) SKIP="$SKIP,seccfg" ;;
        -h|--help) sed -n '2,28p' "$0"; exit 0 ;;
        -*) die "unknown option $a" ;;
        *) DIR="$a" ;;
    esac
done
SKIP="${SKIP#,}"
[ -n "$DIR" ] || die "usage: $0 [--verify|--plan] [--no-userdata] [--no-super] [--no-seccfg] <dump-dir>"
[ -d "$DIR" ] || die "dump dir not found: $DIR"

if [ "$MODE" = write ] || [ "$MODE" = verify ]; then
    say "verifying $DIR/SHA256SUMS.txt"
    ( cd "$DIR" && sha256sum --quiet -c SHA256SUMS.txt ) \
        || die "checksum mismatch - do NOT restore from this dump"
    note "all checksums match"
fi

if [ "$MODE" = write ]; then
    [ -x "$PY" ] || die "python venv missing: $PY"
    "$PY" -c 'import usb, Cryptodome, serial' 2>/dev/null \
        || die "mtkclient deps missing in $PY (install python-pyusb python-pycryptodomex python-pyserial or use /tmp/mtk-venv)"
fi

WORK="$(mktemp -d "${TMPDIR:-/tmp}/hibreak-restore.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
CMDS="$WORK/cmds.txt"
PARA_CLEAN="$WORK/para-clean.bin"
ZERO_1M="$WORK/zero1m.bin"

# ---------------------------------------------------------------- write list
mapfile -t FILES < <(cd "$DIR" && ls -1 *.bin 2>/dev/null | grep -v '^gpt' | sort)
[ "${#FILES[@]}" -gt 0 ] || die "no partition images in $DIR"

if [ -f "$DIR/gpt.txt" ]; then
    mapfile -t KNOWN < <(sed -n 's/^\([A-Za-z0-9_]*\): *Offset.*/\1/p' "$DIR/gpt.txt")
    [ "${#KNOWN[@]}" -gt 0 ] || die "could not parse partition names from $DIR/gpt.txt"
    kept=()
    for f in "${FILES[@]}"; do
        part="${f%.bin}"
        hit=0
        for k in "${KNOWN[@]}"; do [ "$part" = "$k" ] && { hit=1; break; }; done
        if [ "$hit" = 1 ]; then
            kept+=("$f")
        else
            note "skipping $f (not a partition in gpt.txt)"
        fi
    done
    FILES=("${kept[@]}")
fi

# ---------------------------------------------------------------- clean para
SKIP_SECCFG=0
SKIP_USERDATA=0
SKIP_SUPER=0
case ",$SKIP," in *,seccfg,*) SKIP_SECCFG=1 ;; esac
case ",$SKIP," in *,userdata,*) SKIP_USERDATA=1 ;; esac
case ",$SKIP," in *,super,*) SKIP_SUPER=1 ;; esac

if [ -f "$DIR/para.bin" ]; then
    python3 - "$DIR/para.bin" "$PARA_CLEAN" "$SKIP_SECCFG" <<'PY' || die "failed to build clean para"
import sys, zlib
d = bytearray(open(sys.argv[1], "rb").read())
skip_seccfg = sys.argv[3] == "1"
bc = d.find(b"BCAB")
if bc < 4:
    sys.exit("dump para has no BCAB block - refusing")
base = bc - 4
print("    dump misc command:", d[0:64].rstrip(b"\x00") or b"(empty)")
d[0:64] = b"\x00" * 64
if skip_seccfg:
    d[0x1000:0x1004] = b"\x01\x00\x00\x00"
stored = int.from_bytes(d[base + 28:base + 32], "little")
calc = zlib.crc32(bytes(d[base:base + 28])) & 0xffffffff
if stored != calc:
    sys.exit("dump para BCAB CRC invalid - refusing")
open(sys.argv[2], "wb").write(d)
extra = ", ota-pass=1 at 0x1000 (--no-seccfg)" if skip_seccfg else ""
print(f"    clean para: BCAB kept at {base:#x}, crc ok, misc command cleared{extra}")
PY
fi

# ---------------------------------------------------------------- build command list
# Write all small partitions first, wipe md_udc/userdata if needed, and write
# super.bin LAST so a multi-GB USB drop never leaves LK/boot/vbmeta/para half-restored.
list=""
count=0
has_super=0
has_userdata_img=0
for f in "${FILES[@]}"; do
    part="${f%.bin}"
    [ "$part" = "userdata" ] && has_userdata_img=1
    case ",$SKIP," in *",$part,"*) continue ;; esac
    if [ "$part" = "super" ]; then
        has_super=1
        continue
    fi
    if [ "$part" = "md_udc" ] && [ "$SKIP_USERDATA" -eq 0 ] && [ "$has_userdata_img" -eq 0 ]; then
        # Skip stale dump md_udc.bin when userdata is being wiped; both will be freshly formatted on boot.
        continue
    fi
    src="$DIR/$f"
    if [ "$part" = para ] && [ -s "$PARA_CLEAN" ]; then
        src="$PARA_CLEAN"
    fi
    printf 'w %s %s\n' "$part" "$src" >> "$CMDS"
    list="$list $part"
    count=$((count + 1))
done

wipe_actions=""
if [ "$SKIP_USERDATA" -eq 0 ] && [ "$has_userdata_img" -eq 0 ]; then
    dd if=/dev/zero of="$ZERO_1M" bs=1048576 count=1 status=none || die "failed to create zero1m"
    printf 'e md_udc\nw md_udc %s\ne userdata\nw userdata %s\n' "$ZERO_1M" "$ZERO_1M" >> "$CMDS"
    wipe_actions="md_udc+userdata (erase + 1 MiB zero header for formattable)"
fi

if [ "$has_super" -eq 1 ]; then
    printf 'w super %s/super.bin\n' "$DIR" >> "$CMDS"
    list="$list super"
    count=$((count + 1))
fi

say "restore plan ($count partitions, skip: ${SKIP:-none})"
printf '%s\n' "$list" | fold -s -w 76 | sed 's/^ */    /'
[ -n "$wipe_actions" ] && note "wipe: $wipe_actions"
note "command file: $CMDS"

if [ "$MODE" = verify ]; then
    say "verify only - nothing written"
    exit 0
fi
if [ "$MODE" = plan ]; then
    say "plan only - nothing written"
    exit 0
fi

# ---------------------------------------------------------------- confirm
say "WARNING"
note "This writes $count partitions and restores stock firmware."
[ "$SKIP_SECCFG" -eq 0 ] && note "seccfg will be restored (re-locks bootloader)."
[ "$SKIP_SECCFG" -eq 1 ] && note "seccfg skipped (--no-seccfg): bootloader stays unlocked; ota-pass=1 set in para."
note "The phone will power off afterwards. Press power to boot."
if [ "${YES:-0}" != "1" ]; then
    read -r -p "Type RESTORE to continue: " ans </dev/tty || ans=""
    [ "$ans" = "RESTORE" ] || { echo "aborted"; exit 1; }
fi

rm -f "$ROOT/.state" "$ROOT/mtkclient/.state"
LOG="$WORK/restore.log"
[ -w "$DIR" ] && LOG="$DIR/restore.log"
printf 'reset\n' >> "$CMDS"

if [ "$(id -u)" -eq 0 ]; then
    SUDO=""
elif sudo -n true 2>/dev/null; then
    SUDO="sudo -n"
else
    die "mtkclient needs root (USB node permissions); run with sudo"
fi

say "waiting for BROM"
note "Power off the phone (hold Power ~20 s if looping), then plug USB."
note "(If adb is already booted, rebooting to edl in 3 s.)"
( cd "$ROOT" && $SUDO "$PY" "$MTK" script "$CMDS" \
      --vid 0x0e8d --pid 0x2000 ) > "$LOG" 2>&1 &
PID=$!
sleep 3
adb reboot edl >/dev/null 2>&1 || true
wait "$PID" || true

# Check if small partitions landed even if super.bin dropped mid-transfer
wrote_count=$(grep -c 'Wrote ' "$LOG" 2>/dev/null || true)
wrote_super=$(grep -c "Wrote .*super\.bin" "$LOG" 2>/dev/null || true)

if [ "$has_super" -eq 1 ] && [ "${wrote_super:-0}" -eq 0 ] && [ "${wrote_count:-0}" -gt 0 ]; then
    say "super.bin did not finish in single BROM session; resuming in 200 MiB chunks"
    SUPER_CHUNKS_DIR="$WORK/super-chunks" MTK_PY="$PY" \
        $SUDO bash "$ROOT/tools/write-super-chunks.sh" "$DIR/super.bin" 0 200 2>&1 | tee -a "$LOG"
    if grep -q "== complete:" "$LOG"; then
        wrote_super=1
    fi
fi

say "result"
if [ "${wrote_count:-0}" -gt 0 ] && { [ "$has_super" -eq 0 ] || [ "${wrote_super:-0}" -gt 0 ]; }; then
    note "wrote $wrote_count partitions (super=$wrote_super) - see $LOG"
else
    note "restore incomplete (wrote=$wrote_count, super=$wrote_super) - check $LOG"
    tail -40 "$LOG" | sed 's/^/    /'
    exit 1
fi
if [ "$SKIP_SECCFG" -eq 1 ]; then
    note "Boot stock (first boot clears verity eio and may power off once after 5 s — unplug & press Power once)."
    note "Then confirm: ro.boot.flash.locked=0, ro.boot.veritymode=enforcing"
else
    note "Boot stock, then confirm:"
    note "  adb shell getprop ro.boot.flash.locked      -> 1"
    note "  adb shell getprop ro.boot.verifiedbootstate -> green"
fi

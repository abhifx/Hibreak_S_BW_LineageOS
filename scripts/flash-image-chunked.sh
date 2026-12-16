#!/usr/bin/env bash
# Flash an image to an absolute flash offset, in pieces, resuming across
# mtkclient sessions (the BROM link on this unit drops every 10 s - 3 min).
#
#   tools/flash-image-chunked.sh <image> <abs-offset 0x...> [piece-MiB] [start-byte]
#
# Example:
#   tools/flash-image-chunked.sh gsi/system-td-arm64-vanilla.img 0x5d000000 64
#   tools/flash-image-chunked.sh gsi/system-td-arm64-vanilla.img 0x5d000000 64 0x60000000
#
# Piece files and the "done" state live in
# ${HIBREAK_WORK:-/mnt/c/hibreak-work}/flash-chunks/<image>/, so a re-run only
# writes what is missing.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MTK="$ROOT/mtkclient/mtk.py"
. "$ROOT/tools/mtk-python.sh"
PY="${MTK_PY:-$(mtk_python "$ROOT")}"

IMG="$1"; OFF_HEX="$2"; PIECE_MB="${3:-64}"; START="${4:-0}"
[ -f "$IMG" ] || { echo "missing image: $IMG" >&2; exit 1; }
OFF=$(( OFF_HEX ))
START=$(( START ))
SIZE=$(stat -c %s "$IMG")
PIECE=$((PIECE_MB * 1024 * 1024 / 4096 * 4096))
[ "$START" -ge 0 ] && [ "$START" -lt "$SIZE" ] || { echo "bad start: $START" >&2; exit 1; }

NAME=$(basename "$IMG" | tr -c 'A-Za-z0-9._-' '_')
DIR="${HIBREAK_WORK:-/mnt/c/hibreak-work}/flash-chunks/$NAME"
STATE="$DIR/done.txt"
mkdir -p "$DIR"
touch "$STATE"

echo "image    : $IMG ($SIZE bytes)"
echo "flash at : 0x$(printf %x "$OFF")"
echo "pieces   : ${PIECE_MB} MiB from $(printf '0x%x' "$START")"
echo "state    : $STATE"

# ---------------------------------------------------------------- pieces
off=$START
i=0
: > "$DIR/pieces.txt"
while [ "$off" -lt "$SIZE" ]; do
    this=$PIECE
    [ $((off + this)) -gt "$SIZE" ] && this=$((SIZE - off))
    f="$DIR/p$(printf '%08x' "$off").img"
    if [ ! -f "$f" ] || [ "$(stat -c %s "$f")" -ne "$this" ]; then
        dd if="$IMG" of="$f" bs=4096 skip=$((off / 4096)) count=$((this / 4096)) \
           status=none || exit 1
    fi
    echo "wo 0x$(printf %x $((OFF + off))) $this $f" >> "$DIR/pieces.txt"
    off=$((off + this))
    i=$((i + 1))
done
mapfile -t P < "$DIR/pieces.txt"
echo "pieces to consider: ${#P[@]}"

declare -A done_piece
while read -r f; do [ -n "$f" ] && done_piece[$f]=1; done < "$STATE"

# ---------------------------------------------------------------- retry loop
for attempt in $(seq 1 60); do
    CMDS=""
    n=0
    for line in "${P[@]}"; do
        f=$(echo "$line" | awk '{print $4}')
        [ -n "${done_piece[$f]:-}" ] && continue
        CMDS+="$line;"
        n=$((n + 1))
    done
    [ "$n" -eq 0 ] && break
    echo "=== attempt $attempt: $n piece(s) left"
    rm -f "$ROOT/.state" "$ROOT/mtkclient/.state"
    printf '%s' "$CMDS" > "$DIR/cmds.txt"
    timeout 300 sudo -n "$PY" "$MTK" multi "$(cat "$DIR/cmds.txt")" \
        --vid 0x0e8d --pid 0x2000 > "$DIR/attempt.log" 2>&1
    wrote=0
    for line in "${P[@]}"; do
        f=$(echo "$line" | awk '{print $4}')
        if grep -aq "Wrote $f" "$DIR/attempt.log"; then
            done_piece[$f]=1
            echo "$f" >> "$STATE"
            wrote=$((wrote + 1))
        fi
    done
    echo "    confirmed $wrote piece(s) this attempt (total $(wc -l < "$STATE"))"
    if [ "$wrote" -eq 0 ]; then
        pgrep -af "[m]tk.py" | awk '{print $1}' | xargs -r sudo -n kill 2>/dev/null
        sleep 2
    fi
done

left=0
for line in "${P[@]}"; do [ -z "${done_piece[$(echo "$line" | awk '{print $4}')]:-}" ] && left=$((left + 1)); done
echo "=== pieces remaining: $left"
[ "$left" -eq 0 ] && exit 0 || exit 1

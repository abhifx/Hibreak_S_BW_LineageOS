#!/usr/bin/env bash
# Flash the released slot-b images using fastbootd.
#
# Usage:
#   IMAGES=/path/to/final-20261216 scripts/flash-lineageos-b.sh [--boot]
#
#   --boot  Also flash boot/vbmeta in LK fastboot first (only needed when the
#           boot image/recovery is broken). Without it, the phone must already
#           be able to enter fastbootd via `adb reboot fastboot` or recovery.
set -euo pipefail
IMAGES=${IMAGES:?set IMAGES to the directory containing the release .img files}
SLOT=${SLOT:-b}
WANT_BOOT=0
[ "${1:-}" = "--boot" ] && WANT_BOOT=1

need() { [ -f "$IMAGES/$1" ] || { echo "missing $IMAGES/$1" >&2; exit 1; }; }
for f in boot-recovery.img vbmeta-flags3.img vbmeta_system.img \
         system.img system_ext.img product-gapps.img; do need "$f"; done

is_userspace() {
    fastboot getvar is-userspace 2>&1 | tr -d '\r' | awk -F': *' '/is-userspace/ {print $2; exit}'
}

if [ "$WANT_BOOT" = 1 ]; then
    echo "== waiting for LK fastboot..."
    until fastboot getvar is-userspace >/dev/null 2>&1; do sleep 1; done
    [ "$(is_userspace)" = "no" ] || { echo "Need LK fastboot (is-userspace: no)" >&2; exit 1; }
    fastboot flash "boot_$SLOT"          "$IMAGES/boot-recovery.img"
    fastboot flash "vbmeta_$SLOT"        "$IMAGES/vbmeta-flags3.img"
    fastboot flash "vbmeta_system_$SLOT" "$IMAGES/vbmeta_system.img"
    fastboot reboot fastboot
    sleep 5
fi

echo "== waiting for fastbootd..."
until fastboot getvar is-userspace >/dev/null 2>&1; do sleep 1; done
[ "$(is_userspace)" = "yes" ] || {
    echo "Not in fastbootd. Run 'adb reboot fastboot' or pick Recovery -> Reboot to fastboot." >&2
    exit 1
}

fastboot --set-active="$SLOT" || true
fastboot resize-logical-partition "system_$SLOT"     1073127424
fastboot flash "system_$SLOT" "$IMAGES/system.img"
fastboot resize-logical-partition "system_ext_$SLOT" 525987840
fastboot flash "system_ext_$SLOT" "$IMAGES/system_ext.img"
fastboot resize-logical-partition "product_$SLOT"    1623306240
fastboot flash "product_$SLOT" "$IMAGES/product-gapps.img"
fastboot reboot
echo "Flashed to slot $SLOT; phone should reboot to LineageOS."

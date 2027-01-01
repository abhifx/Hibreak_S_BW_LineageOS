#!/usr/bin/env bash
# Apply the HiBreak S grayscale patches at runtime (no partition writes).
#
# Three patches are installed:
#   1. /vendor/lib64/hw/hwcomposer.mt6765.so (tmpfs bind mount):
#      - enables the vendor imageSmoothing pass for HD 256 (0xB1),
#        Fast (0xB2), Extreme (0xB3), Regal (0xB4) and the GC16 clean
#        refresh (mode 4), and passes kernel dither type 5 ("no dither")
#        so the kernel does not re-dither/crush the FS16 output;
#      - fixes the mono-panel prevDst self-lock crash.
#   2. /system/bin/surfaceflinger (tmpfs bind mount):
#      - the HD/16-level e-ink shader outputs continuous neutral luma with a
#        neutral luma with identity tone by default (no 16-level bar crushing)
#        and a fixed 1.5% luma toe/shoulder for solid pure black/white; the
#        composer's error diffusion is the only 16-level quantiser.
#      - fast modes (gamma16=1) keep continuous linear luma as before.
#   3. /vendor/lib64/libimage_process.so (tmpfs bind mount):
#      - replaces xrz::EffectTask::colorDither with a column-major serpentine
#        Floyd-Steinberg scan (7/3/5/1, same 16-level LUT 0,17,...,255) with a
#        small +/-1 code hash threshold jitter windowed away from 0/255 and
#        endpoint source locks (src 0 -> level 0, src 255 -> level 255) so solid black/white
#        survive adjacent errors. The panel-native buffer is 1440x720 landscape;
#        the original row-major FS scans perpendicular to a portrait horizontal
#        gradient and makes stripes. Scanning landscape columns (portrait rows)
#        moves the inner scan along the gradient; serpentine order decorrelates
#        scanlines and the jitter breaks residual column bands.
#
# Revert with revert.sh or simply reboot: tmpfs + bind mounts are not persistent.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
serial=${ANDROID_SERIAL:-}
adb_args=()
if [ -n "$serial" ]; then adb_args=(-s "$serial"); fi

adb "${adb_args[@]}" root >/dev/null 2>&1 || true
adb "${adb_args[@]}" wait-for-device
adb "${adb_args[@]}" push "$here/hwcomposer.mt6765.fs16.so" /data/local/tmp/hwc_fs16_payload.so >/dev/null
adb "${adb_args[@]}" push "$here/surfaceflinger.fs16.bin" /data/local/tmp/sf_fs16_payload.so >/dev/null
adb "${adb_args[@]}" push "$here/libimage_process.coldither.so" /data/local/tmp/libimage_process_payload.so >/dev/null
adb "${adb_args[@]}" push "$here/gamma-watch.sh" /data/local/tmp/hwc_fs16_gamma_watch.sh >/dev/null

adb "${adb_args[@]}" shell 'set -e
# --- composer ---
D=/data/local/tmp/hwc_fs16
umount -l /vendor/lib64/hw/hwcomposer.mt6765.so 2>/dev/null || true
umount -l "$D/mnt" 2>/dev/null || true
rm -rf "$D"
mkdir -p "$D/mnt"
mount -t tmpfs -o mode=755 tmpfs "$D/mnt"
cp /data/local/tmp/hwc_fs16_payload.so "$D/mnt/hwcomposer.mt6765.so"
chmod 644 "$D/mnt/hwcomposer.mt6765.so"
chcon u:object_r:vendor_file:s0 "$D/mnt/hwcomposer.mt6765.so"
mount --bind "$D/mnt/hwcomposer.mt6765.so" /vendor/lib64/hw/hwcomposer.mt6765.so
got=$(sha256sum /vendor/lib64/hw/hwcomposer.mt6765.so | cut -d" " -f1)
[ "$got" = "70a584f339a726b291c20024331b9efbf01473ba8ee4b04156bcf1dbab1174ef" ] || {
  echo "unexpected composer hash: $got" >&2; exit 1; }

# --- image processing library (column-major serpentine FS) ---
L=/data/local/tmp/lib_fs16
umount -l /vendor/lib64/libimage_process.so 2>/dev/null || true
umount -l "$L/mnt" 2>/dev/null || true
rm -rf "$L"
mkdir -p "$L/mnt"
mount -t tmpfs -o mode=755 tmpfs "$L/mnt"
cp /data/local/tmp/libimage_process_payload.so "$L/mnt/libimage_process.so"
chmod 644 "$L/mnt/libimage_process.so"
chcon u:object_r:vendor_file:s0 "$L/mnt/libimage_process.so"
mount --bind "$L/mnt/libimage_process.so" /vendor/lib64/libimage_process.so
got=$(sha256sum /vendor/lib64/libimage_process.so | cut -d" " -f1)
[ "$got" = "f546c1868d97cbe42b4cadd131fb2289be77af2c989427fbef851e6ed67d9f95" ] || {
  echo "unexpected libimage_process hash: $got" >&2; exit 1; }

# --- surfaceflinger ---
S=/data/local/tmp/sf_fs16
umount -l /system/bin/surfaceflinger 2>/dev/null || true
umount -l "$S/mnt" 2>/dev/null || true
rm -rf "$S"
mkdir -p "$S/mnt"
mount -t tmpfs -o mode=755 tmpfs "$S/mnt"
cp /data/local/tmp/sf_fs16_payload.so "$S/mnt/surfaceflinger"
chmod 755 "$S/mnt/surfaceflinger"
chcon u:object_r:surfaceflinger_exec:s0 "$S/mnt/surfaceflinger"
mount --bind "$S/mnt/surfaceflinger" /system/bin/surfaceflinger
got=$(sha256sum /system/bin/surfaceflinger | cut -d" " -f1)
[ "$got" = "6141cfefad587e9484c9d39dbcf92aee44e69c9cb3a722585d4de3acd9483996" ] || {
  echo "unexpected surfaceflinger hash: $got" >&2; exit 1; }

setprop vendor.xrz.hwc.image_smoothing_suppoort 1
setprop debug.sf.eink_render 3
setprop debug.sf.eink_enhance 100
setprop debug.sf.eink.fs_gamma_x100 100
setprop debug.sf.eink.gamma16_x100 100
setprop debug.sf.eink_kernel_dither 1
# The shader ignores the old init.rc 0.1..0.9 output window (zero terms keep
# the uniforms alive); reset it so the props match the actual full-range output.
setprop debug.sf.eink.out_lo_x1000 0
setprop debug.sf.eink.out_hi_x1000 1000
settings put system hibreak_eink_speed_mode regal
# Panel-side AA (runtime-only knob; the driver resets it at boot).
echo "1 1" > /sys/kernel/debug/eink_debug/anti_alias 2>/dev/null || true
chmod 755 /data/local/tmp/hwc_fs16_gamma_watch.sh
[ -f /data/local/tmp/hwc_fs16_gamma_watch.pid ] && kill $(cat /data/local/tmp/hwc_fs16_gamma_watch.pid) 2>/dev/null || true
setsid sh /data/local/tmp/hwc_fs16_gamma_watch.sh >/dev/null 2>&1 &
setprop ctl.restart vendor.hwcomposer-2-1
echo "mounted patched hwcomposer + libimage_process + surfaceflinger; composer restart requested"
'

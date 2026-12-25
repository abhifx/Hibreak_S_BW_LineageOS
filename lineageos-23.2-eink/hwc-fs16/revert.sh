#!/usr/bin/env bash
# Undo the runtime composer + libimage_process + SurfaceFlinger patches without rebooting.
set -euo pipefail

serial=${ANDROID_SERIAL:-}
adb_args=()
if [ -n "$serial" ]; then adb_args=(-s "$serial"); fi

adb "${adb_args[@]}" root >/dev/null 2>&1 || true
adb "${adb_args[@]}" wait-for-device
adb "${adb_args[@]}" shell '
D=/data/local/tmp/hwc_fs16
S=/data/local/tmp/sf_fs16
L=/data/local/tmp/lib_fs16
umount -l /vendor/lib64/hw/hwcomposer.mt6765.so 2>/dev/null || true
umount -l "$D/mnt" 2>/dev/null || true
umount -l /vendor/lib64/libimage_process.so 2>/dev/null || true
umount -l "$L/mnt" 2>/dev/null || true
umount -l /system/bin/surfaceflinger 2>/dev/null || true
umount -l "$S/mnt" 2>/dev/null || true
setprop vendor.xrz.hwc.image_smoothing_suppoort 0
setprop debug.sf.eink_render 2
setprop debug.sf.eink.gamma16_x100 180
setprop debug.sf.eink_kernel_dither 1
[ -f /data/local/tmp/hwc_fs16_gamma_watch.pid ] && kill $(cat /data/local/tmp/hwc_fs16_gamma_watch.pid) 2>/dev/null || true
setprop ctl.restart vendor.hwcomposer-2-1
rm -rf "$D" "$S" "$L" /data/local/tmp/hwc_fs16_payload.so /data/local/tmp/sf_fs16_payload.so /data/local/tmp/libimage_process_payload.so /data/local/tmp/hwc_fs16_gamma_watch.sh /data/local/tmp/hwc_fs16_gamma_watch.pid
echo "original composer + libimage_process + surfaceflinger restored; composer restart requested"
'

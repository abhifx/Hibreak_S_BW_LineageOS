#!/usr/bin/env bash
# Remove the persistent boot hook and persistent payload store. Reboot after
# running to return to the stock composer/SF/libimage_process.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
serial=${ANDROID_SERIAL:-}
adb_args=()
[ -n "$serial" ] && adb_args=(-s "$serial")
ad="${adb_args[*]}"
adb ${ad} root >/dev/null 2>&1 || true
adb ${ad} wait-for-device
[ "$(adb ${ad} shell id -u | tr -d '\r')" = "0" ] || { echo "adb root required" >&2; exit 1; }
adb ${ad} remount >/dev/null 2>&1 || true
adb ${ad} shell '
if [ -f /data/local/hwc_fs16/hbdebug.sh.orig ]; then
  cp /data/local/hwc_fs16/hbdebug.sh.orig /system_ext/bin/hbdebug.sh
  chmod 755 /system_ext/bin/hbdebug.sh
  chcon u:object_r:hbdebug_exec:s0 /system_ext/bin/hbdebug.sh
fi
p=$(cat /data/local/tmp/hwc_fs16_gamma_watch.pid 2>/dev/null); [ -n "$p" ] && kill "$p" 2>/dev/null || true
rm -f /data/local/tmp/hwc_fs16_gamma_watch.pid
umount -l /vendor/lib64/hw/hwcomposer.mt6765.so 2>/dev/null || true
umount -l /vendor/lib64/libimage_process.so 2>/dev/null || true
umount -l /system/bin/surfaceflinger 2>/dev/null || true
rm -rf /data/local/hwc_fs16
setprop vendor.xrz.hwc.image_smoothing_suppoort 0
setprop debug.sf.eink_render 2
setprop debug.sf.eink.gamma16_x100 180
setprop debug.sf.eink_kernel_dither 1
echo "removed persistent hook/store; reboot to restore stock binaries"
'

#!/usr/bin/env bash
# Install boot persistence for the HiBreak S grayscale patch using the
# userdebug overlayfs (scratch partition) and the built-in root hbdebug service.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
serial=${ANDROID_SERIAL:-}
adb_args=()
[ -n "$serial" ] && adb_args=(-s "$serial")
ad="${adb_args[*]}"

adb ${ad} root >/dev/null 2>&1 || true
adb ${ad} wait-for-device
[ "$(adb ${ad} shell id -u | tr -d '\r')" = "0" ] || { echo "adb root required" >&2; exit 1; }

adb ${ad} shell 'mkdir -p /data/local/hwc_fs16; chmod 700 /data/local/hwc_fs16'
for f in boot-apply.sh boot-post.sh gamma-watch.sh hbdebug.sh.orig hbdebug.sh.patched \
         hwcomposer.mt6765.fs16.so surfaceflinger.fs16.bin libimage_process.coldither.so; do
  adb ${ad} push "$here/$f" "/data/local/hwc_fs16/$f" >/dev/null
done
adb ${ad} shell 'chmod 755 /data/local/hwc_fs16/boot-apply.sh /data/local/hwc_fs16/boot-post.sh /data/local/hwc_fs16/gamma-watch.sh /data/local/hwc_fs16/hbdebug.sh.patched; chmod 644 /data/local/hwc_fs16/hbdebug.sh.orig /data/local/hwc_fs16/*.so /data/local/hwc_fs16/*.bin'

# Enable the persistent overlayfs on /system_ext (upperdir lives on /mnt/scratch).
adb ${ad} remount >/dev/null 2>&1 || true
adb ${ad} shell 'cp /data/local/hwc_fs16/hbdebug.sh.patched /system_ext/bin/hbdebug.sh && chmod 755 /system_ext/bin/hbdebug.sh && chcon u:object_r:hbdebug_exec:s0 /system_ext/bin/hbdebug.sh'
adb ${ad} shell 'sha256sum /system_ext/bin/hbdebug.sh | grep -q 7dd2e63b2dd2a78feeb09a104deeedde61a0124e334f1c9f395f5014cba1601d' || {
  echo "unexpected hbdebug.sh after copy" >&2; exit 1; }

# Keep overlayfs ONLY for /system_ext. Empty overlays for /system (and
# /vendor,/product) make init's overlay_remounter domain fail to read the
# unlabeled /system/build.prop, so device props such as
# debug.sf.force_client_composition=1 are not loaded and HWC freezes at the
# boot logo. Move those unused upperdirs away before rebooting.
adb ${ad} shell 'for p in system vendor product; do if [ -d /mnt/scratch/overlay/$p ]; then mv /mnt/scratch/overlay/$p /mnt/scratch/overlay/$p.disabled; fi; done'

# Persist the advanced speed mode (Regal) and enable the runtime now as well.
adb ${ad} shell 'settings put system hibreak_eink_speed_mode regal; settings get system hibreak_eink_speed_mode'
adb ${ad} shell 'sh /data/local/hwc_fs16/boot-apply.sh'
if [ "${1:-}" = "--reboot" ]; then
  adb ${ad} reboot
fi
echo "Persistent boot hook installed in /system_ext/bin/hbdebug.sh (overlayfs)."
echo "Reboot to activate; runtime mounts are also applied now via boot-apply.sh."

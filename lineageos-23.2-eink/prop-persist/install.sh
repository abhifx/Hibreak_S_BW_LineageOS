#!/usr/bin/env bash
# Install prop-only e-ink persistence via /system_ext/bin/hbdebug.sh (overlayfs).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
serial=${ANDROID_SERIAL:-}
adb_args=()
[ -n "$serial" ] && adb_args=(-s "$serial")
ad="${adb_args[*]}"

adb ${ad} root >/dev/null 2>&1 || true
adb ${ad} wait-for-device
[ "$(adb ${ad} shell id -u | tr -d '\r')" = "0" ] || { echo "adb root required" >&2; exit 1; }

adb ${ad} shell 'mkdir -p /data/local/eink_persist && chmod 700 /data/local/eink_persist'
for f in early-props.sh post-props.sh gamma-watch.sh hbdebug.sh.orig hbdebug.sh.patched; do
  adb ${ad} push "$here/$f" "/data/local/eink_persist/$f" >/dev/null
  adb ${ad} shell "tr -d '\r' < /data/local/eink_persist/$f > /data/local/eink_persist/$f.tmp && mv /data/local/eink_persist/$f.tmp /data/local/eink_persist/$f"
done
adb ${ad} shell 'chmod 755 /data/local/eink_persist/early-props.sh /data/local/eink_persist/post-props.sh /data/local/eink_persist/gamma-watch.sh /data/local/eink_persist/hbdebug.sh.patched && chmod 644 /data/local/eink_persist/hbdebug.sh.orig'

adb ${ad} remount >/dev/null 2>&1 || true
adb ${ad} shell 'cp /data/local/eink_persist/hbdebug.sh.patched /system_ext/bin/hbdebug.sh && chmod 755 /system_ext/bin/hbdebug.sh && chcon u:object_r:hbdebug_exec:s0 /system_ext/bin/hbdebug.sh'

# CRITICAL: keep overlayfs ONLY for /system_ext so /system/build.prop stays readable at boot.
adb ${ad} shell 'for p in system vendor product; do if [ -d /mnt/scratch/overlay/$p ]; then rm -rf /mnt/scratch/overlay/$p.disabled; mv /mnt/scratch/overlay/$p /mnt/scratch/overlay/$p.disabled; fi; done'

echo "Overlay state:"
adb ${ad} shell 'ls -la /mnt/scratch/overlay'

if [ "${1:-}" = "--reboot" ]; then
  adb ${ad} reboot
else
  echo "Installed. Reboot to activate early-boot props (or re-run with --reboot)."
fi

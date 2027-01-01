#!/usr/bin/env bash
# Revert prop-only e-ink persistence and restore stock /system_ext/bin/hbdebug.sh.
set -euo pipefail
serial=${ANDROID_SERIAL:-}
adb_args=()
[ -n "$serial" ] && adb_args=(-s "$serial")
ad="${adb_args[*]}"

adb ${ad} root >/dev/null 2>&1 || true
adb ${ad} wait-for-device
[ "$(adb ${ad} shell id -u | tr -d '\r')" = "0" ] || { echo "adb root required" >&2; exit 1; }

adb ${ad} remount >/dev/null 2>&1 || true
adb ${ad} shell 'if [ -f /data/local/eink_persist/hbdebug.sh.orig ]; then cp /data/local/eink_persist/hbdebug.sh.orig /system_ext/bin/hbdebug.sh && chmod 755 /system_ext/bin/hbdebug.sh && chcon u:object_r:hbdebug_exec:s0 /system_ext/bin/hbdebug.sh; fi'
adb ${ad} shell 'for p in system vendor product; do if [ -d /mnt/scratch/overlay/$p ]; then rm -rf /mnt/scratch/overlay/$p.disabled; mv /mnt/scratch/overlay/$p /mnt/scratch/overlay/$p.disabled; fi; done'
adb ${ad} shell 'rm -rf /data/local/eink_persist'

if [ "${1:-}" = "--reboot" ]; then
  adb ${ad} reboot
else
  echo "Reverted to stock hbdebug.sh and removed /data/local/eink_persist. Reboot to restore stock boot props."
fi

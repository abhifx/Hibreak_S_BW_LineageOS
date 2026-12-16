#!/system/bin/sh
# Bring-up log collector (userdebug/eng builds only; see debug/Android.bp and sepolicy/debug).
# Leaves boot logs in /metadata/hbdebug, readable from recovery adb:
#   adb shell 'mount -t ext4 /dev/block/by-name/md_udc /metadata'; adb pull /metadata/hbdebug

D=/metadata/hbdebug
RUN_SECONDS=240

rm -rf "$D.old"
[ -d "$D" ] && mv "$D" "$D.old"
mkdir -p "$D"
echo "start uptime=$(cat /proc/uptime)" > "$D/status"

logcat -b all -G 16M 2>/dev/null
logcat -b all -v threadtime -f "$D/logcat.txt" -r 1536 -n 2 &
LOGCAT=$!

n=0
while [ $((n * 15)) -lt $RUN_SECONDS ]; do
    dmesg > "$D/dmesg.txt" 2>&1
    getprop > "$D/props.txt" 2>&1
    ps -AZ > "$D/ps.txt" 2>&1
    echo "loop $n uptime=$(cat /proc/uptime)" >> "$D/status"
    n=$((n + 1))
    sleep 15
done

dmesg > "$D/dmesg.txt" 2>&1
kill $LOGCAT
wait "$LOGCAT" 2>/dev/null || true
echo "done uptime=$(cat /proc/uptime)" >> "$D/status"
sync

if [ -e /metadata/hbdebug.reboot ]; then
    rm -f /metadata/hbdebug.reboot
    echo "rebooting to recovery (marker)" >> "$D/status"
    sync
    setprop sys.powerctl reboot,recovery
fi

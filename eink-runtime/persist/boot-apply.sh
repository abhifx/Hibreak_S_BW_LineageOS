#!/system/bin/sh
# Early boot (post-fs, root, hbdebug service): install the three tmpfs bind mounts
# before SurfaceFlinger / the composer start. Payloads live in /data/local/hwc_fs16.
STORE=/data/local/hwc_fs16
LOG=$STORE/boot-apply.log
exec >>"$LOG" 2>&1
echo "=== boot-apply uptime=$(cat /proc/uptime) ==="

# --- composer ---
D=$STORE/mnt_hwc
umount -l /vendor/lib64/hw/hwcomposer.mt6765.so 2>/dev/null
umount -l "$D" 2>/dev/null
rm -rf "$D"
mkdir -p "$D"
mount -t tmpfs -o mode=755 tmpfs "$D" || echo "mount tmpfs hwc failed"
cp "$STORE/hwcomposer.mt6765.fs16.so" "$D/hwcomposer.mt6765.so"
chmod 644 "$D/hwcomposer.mt6765.so"
chcon u:object_r:vendor_file:s0 "$D/hwcomposer.mt6765.so" 2>/dev/null
mount --bind "$D/hwcomposer.mt6765.so" /vendor/lib64/hw/hwcomposer.mt6765.so || echo "bind hwc failed"

# --- image processing library (serpentine FS + jitter + endpoint lock) ---
L=$STORE/mnt_lib
umount -l /vendor/lib64/libimage_process.so 2>/dev/null
umount -l "$L" 2>/dev/null
rm -rf "$L"
mkdir -p "$L"
mount -t tmpfs -o mode=755 tmpfs "$L" || echo "mount tmpfs lib failed"
cp "$STORE/libimage_process.coldither.so" "$L/libimage_process.so"
chmod 644 "$L/libimage_process.so"
chcon u:object_r:vendor_file:s0 "$L/libimage_process.so" 2>/dev/null
mount --bind "$L/libimage_process.so" /vendor/lib64/libimage_process.so || echo "bind lib failed"

# --- SurfaceFlinger (linear tone + fixed 1.5% endpoint clip) ---
S=$STORE/mnt_sf
umount -l /system/bin/surfaceflinger 2>/dev/null
umount -l "$S" 2>/dev/null
rm -rf "$S"
mkdir -p "$S"
mount -t tmpfs -o mode=755 tmpfs "$S" || echo "mount tmpfs sf failed"
cp "$STORE/surfaceflinger.fs16.bin" "$S/surfaceflinger"
chmod 755 "$S/surfaceflinger"
chcon u:object_r:surfaceflinger_exec:s0 "$S/surfaceflinger" 2>/dev/null
mount --bind "$S/surfaceflinger" /system/bin/surfaceflinger || echo "bind sf failed"

echo "hwc=$(sha256sum /vendor/lib64/hw/hwcomposer.mt6765.so 2>/dev/null | cut -d' ' -f1)"
echo "lib=$(sha256sum /vendor/lib64/libimage_process.so 2>/dev/null | cut -d' ' -f1)"
echo "sf=$(sha256sum /system/bin/surfaceflinger 2>/dev/null | cut -d' ' -f1)"
echo "=== boot-apply done ==="

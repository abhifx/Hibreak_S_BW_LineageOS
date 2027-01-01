#!/system/bin/sh
STORE=/data/local/eink_persist
PAY="$STORE/payloads"
MNT="$STORE/mnt"
exec >"$STORE/post.log" 2>&1
echo "=== post-props (fs16_optionA+cont_bn16+fs16_v3) ctx=$(cat /proc/self/attr/current 2>/dev/null) uptime=$(cat /proc/uptime) ==="

n=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$n" -lt 240 ]; do
    sleep 1
    n=$((n + 1))
done
echo "boot_completed=$(getprop sys.boot_completed) waited=${n}s"
sleep 3

HWC_SRC="$PAY/hwcomposer.mt6765.fs16_optionA.so"
LIB_SRC="$PAY/libimage_process.coldither_v3.so"
SF_SRC="$PAY/surfaceflinger.cont_bn16.bin"
HWC_SHA="28dec5cd697b204f5cf7b2b9b1b30c651f3b731be3f34ba76c026a57068877d7"
# coldither_v3: full-frame serpentine Floyd-Steinberg 7/3/5/1 (Kindle-smooth).
# v4 Stucki variants caused midtone speckle patterns on this panel.
LIB_SHA="f561c4393b8193e6d8eb40b93d221e11bb94c3a7e2e0ffaf86d3b56422660b0a"
SF_SHA="ceab2844baff9915001029a64bd14764dab65fd7c32ba3cfe6a9da212d9260eb"

sha_ok() {
    [ -f "$1" ] && [ "$(sha256sum "$1" | awk '{print $1}')" = "$2" ]
}

mounted_all=0
if sha_ok "$HWC_SRC" "$HWC_SHA" && sha_ok "$LIB_SRC" "$LIB_SHA" && sha_ok "$SF_SRC" "$SF_SHA"; then
    # Unmount any existing bind mounts first
    for t in /vendor/lib64/hw/hwcomposer.mt6765.so /vendor/lib64/libimage_process.so /system/bin/surfaceflinger; do
        while umount "$t" 2>/dev/null; do :; done
    done
    mkdir -p "$MNT"
    chmod 755 "$MNT"
    while umount "$MNT" 2>/dev/null; do :; done
    # Dedicated tmpfs WITHOUT nosuid so init can SELinux-transition to u:r:surfaceflinger:s0
    mount -t tmpfs -o mode=755,suid tmpfs "$MNT"

    cp "$HWC_SRC" "$MNT/hwcomposer.mt6765.so"
    chmod 644 "$MNT/hwcomposer.mt6765.so"
    chcon u:object_r:same_process_hal_file:s0 "$MNT/hwcomposer.mt6765.so"
    mount -o bind "$MNT/hwcomposer.mt6765.so" /vendor/lib64/hw/hwcomposer.mt6765.so

    cp "$LIB_SRC" "$MNT/libimage_process.so"
    chmod 644 "$MNT/libimage_process.so"
    chcon u:object_r:vendor_file:s0 "$MNT/libimage_process.so"
    mount -o bind "$MNT/libimage_process.so" /vendor/lib64/libimage_process.so

    cp "$SF_SRC" "$MNT/surfaceflinger"
    chmod 755 "$MNT/surfaceflinger"
    chcon u:object_r:surfaceflinger_exec:s0 "$MNT/surfaceflinger"
    mount -o bind "$MNT/surfaceflinger" /system/bin/surfaceflinger

    if sha_ok /vendor/lib64/hw/hwcomposer.mt6765.so "$HWC_SHA" \
       && sha_ok /vendor/lib64/libimage_process.so "$LIB_SHA" \
       && sha_ok /system/bin/surfaceflinger "$SF_SHA"; then
        mounted_all=1
        echo "ALL 3 BIND MOUNTS VERIFIED"
    else
        echo "ERROR: mount SHA verification failed"
    fi
else
    echo "ERROR: payload missing or SHA mismatch; skipping bind mounts"
fi

# Set winning props before restarting composer/SF
setprop vendor.xrz.hwc.image_smoothing_suppoort 1
setprop debug.sf.eink_render 3
setprop debug.sf.eink_enhance 100
setprop debug.sf.eink.fs_gamma_x100 100
setprop debug.sf.eink.gamma16_x100 100
setprop debug.sf.eink.gamma_x100 100
setprop debug.sf.eink.white16_x1000 985
setprop debug.sf.eink.fast_greys 0
setprop debug.sf.eink.fast_full 1
setprop vendor.xrz.hibreak_eink_bleach 235
setprop debug.sf.eink.contour 0
setprop debug.hwui.eink_glyphs 4

# Sleep/wake frames also use the golden 16-level path: sleep image in HD (b1),
# wake/unlock first picture in GC16 (mode 4) instead of fast 1-bit.
setprop debug.sf.eink_sleep.mode 177
setprop debug.sf.eink_sleep.clean 4
setprop debug.sf.eink_sleep.wake_mode 4

# Critical for 16-level correctness:
# - kernel_dither=0 -> global_dither=5 (no kernel dither). Static quality frames are
#   dithered by the HWC Stucki worker to exact 16-level values (0,17,...,255); motion
#   frames use the SF 16-level blue-noise shader (fast_greys=0 -> Shader 1).
#   global_dither=5 keeps the kernel from re-dithering/Atkinson-converting them.
# - auto_clean_enabled=1 -> clean_a2=1 (stock automatic fast-mode ghosting cleanup).
setprop debug.sf.eink_kernel_dither 0
setprop vendor.xrz.auto_clean_enabled 1
setprop vendor.xrz.global_refresh_mode 2147483825

# Keep EinkMotion targeting Hyper (183)
setprop debug.sf.eink_motion 1
setprop debug.sf.eink_motion.mode 183
setprop debug.sf.eink_motion.frames 2
setprop debug.sf.eink_motion.end_ms 300
setprop debug.sf.eink_motion.clean_hold_ms 300
setprop debug.sf.eink_motion.reading_bars 0
setprop vendor.xrz.hibreak_motion_fast 1
# Keep IME-driven fast mode off: a stale SF "IME visible" after the keyboard hides
# leaves EinkMotion held in Hyper 183 (1-bit speckles). Active touch/motion frames
# still switch to Hyper dynamically and settle back to the golden mode.
setprop vendor.xrz.hibreak_ime_fast 0

# Current HiBreakParts APK's home fullRefresh() can capture EinkMotion's transient
# Hyper 183 as prevMode and restore it as the resting mode (stuck 1-bit speckles).
# gamma-watch disables hibreak_home_refresh once the settings provider is ready and
# repairs any poisoned 183 (the settings service may not be up yet here at boot).

# Reduce verbose HWC log overhead during video / fast scrolling
setprop persist.vendor.debug.hwc.log I

if [ "$mounted_all" = "1" ]; then
    echo "Restarting vendor.hwcomposer-2-1 to load patched binaries..."
    setprop ctl.restart vendor.hwcomposer-2-1
    sleep 6
    w=0
    while [ -z "$(pidof surfaceflinger)" ] && [ "$w" -lt 20 ]; do
        sleep 1
        w=$((w + 1))
    done
    sleep 2
fi

# Re-assert e-ink tone/bleach props after the composer/SF restart
setprop debug.sf.eink.white16_x1000 985
setprop debug.sf.eink.fast_greys 0
setprop debug.sf.eink.fast_full 1
setprop debug.sf.eink_kernel_dither 0
setprop vendor.xrz.hibreak_eink_bleach 235
# HD 256 (0x800000B1) resting mode: SF Shader 2 outputs continuous luma and
# HWC imageSmoothing runs the full-frame Stucki 16-level error diffusion.
# EinkMotion switches to Hyper (183 / 0xb7) for fast motion and back; SF's
# A2/Hyper shaders output 16-level blue-noise directly (fast_greys=0).
setprop vendor.xrz.global_refresh_mode 2147483825

# Speaker protection: MTK HAL PlaybackACF speaker path uses a 200 Hz 2nd-order
# high-pass so max-volume music no longer overdrives the speaker/amp (crackle).
# The HAL reads this override from /data/vendor/audiohal/audio_param and hot-reloads it.
AUDIO_SRC="$STORE/audio/PlaybackACF_AudioParam.xml"
AUDIO_DST="/data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml"
if [ -f "$AUDIO_SRC" ]; then
    mkdir -p /data/vendor/audiohal/audio_param 2>/dev/null
    if ! cmp -s "$AUDIO_SRC" "$AUDIO_DST" 2>/dev/null; then
        cp "$AUDIO_SRC" "$AUDIO_DST"
    fi
    chown audioserver:audio "$AUDIO_DST" 2>/dev/null
    chmod 600 "$AUDIO_DST" 2>/dev/null
    chcon u:object_r:mtk_audiohal_data_file:s0 "$AUDIO_DST" 2>/dev/null
fi

# Re-assert kernel debugfs nodes and disable FocalTech double-tap-to-wake
echo "1 1" > /sys/kernel/debug/eink_debug/anti_alias 2>/dev/null || true
if [ "$(cat /sys/kernel/debug/eink_debug/global_dither 2>/dev/null)" != "dither=0x5" ]; then
    echo 5 > /sys/kernel/debug/eink_debug/global_dither 2>/dev/null || true
fi
if [ "$(cat /sys/kernel/debug/eink_debug/clean_a2 2>/dev/null)" != "clean_a2=1" ]; then
    echo 1 > /sys/kernel/debug/eink_debug/clean_a2 2>/dev/null || true
fi
for p in /sys/devices/platform/11007000.i2c0/i2c-0/0-0038/fts_gesture_bm /sys/devices/platform/11007000.i2c0/i2c-0/0-0038/fts_gesture_mode; do
    [ -e "$p" ] && echo 0 > "$p" 2>/dev/null || true
done

# Start relaxed gamma-watch.sh (sleep 0.1)
if [ -f "$STORE/gamma-watch.pid" ]; then
    kill "$(cat "$STORE/gamma-watch.pid")" 2>/dev/null || true
fi
setsid sh "$STORE/gamma-watch.sh" >/dev/null 2>&1 </dev/null &

# Re-check fts_gesture after settling (in case restart toggled it)
sleep 2
for p in /sys/devices/platform/11007000.i2c0/i2c-0/0-0038/fts_gesture_bm /sys/devices/platform/11007000.i2c0/i2c-0/0-0038/fts_gesture_mode; do
    [ -e "$p" ] && echo 0 > "$p" 2>/dev/null || true
done

# One clean GC16 kick to clear boot ghosting
setprop vendor.xrz.force_global_refresh_mode 4
service call SurfaceFlinger 1004 >/dev/null 2>&1
sleep 1
setprop vendor.xrz.force_global_refresh_mode -1
# Final resting mode after the boot GC16 kick (EinkMotion adopt this as base).
sleep 1
setprop vendor.xrz.global_refresh_mode 2147483825
sleep 1
# Re-assert IME fast off after HiBreakParts restarts and writes its fixed settings
# (gamma-watch also enforces this continuously).
setprop vendor.xrz.hibreak_ime_fast 0

echo "mounted_all=$mounted_all sf_pid=$(pidof surfaceflinger) hwc_pid=$(pidof android.hardware.graphics.composer@2.1-service)"
echo "hwc_sha=$(sha256sum /vendor/lib64/hw/hwcomposer.mt6765.so | awk '{print $1}')"
echo "lib_sha=$(sha256sum /vendor/lib64/libimage_process.so | awk '{print $1}')"
echo "sf_sha=$(sha256sum /system/bin/surfaceflinger | awk '{print $1}')"
echo "kd=$(getprop debug.sf.eink_kernel_dither) gd=$(cat /sys/kernel/debug/eink_debug/global_dither 2>/dev/null) ac=$(getprop vendor.xrz.auto_clean_enabled) ca2=$(cat /sys/kernel/debug/eink_debug/clean_a2 2>/dev/null) smooth=$(getprop vendor.xrz.hwc.image_smoothing_suppoort)"
echo "aa=$(cat /sys/kernel/debug/eink_debug/anti_alias 2>/dev/null) fts_bm=$(cat /sys/devices/platform/11007000.i2c0/i2c-0/0-0038/fts_gesture_bm 2>/dev/null) fts_mode=$(cat /sys/devices/platform/11007000.i2c0/i2c-0/0-0038/fts_gesture_mode 2>/dev/null | head -n1)"
echo "hwc_log=$(getprop persist.vendor.debug.hwc.log) mode=$(getprop vendor.xrz.global_refresh_mode) ime_fast=$(getprop vendor.xrz.hibreak_ime_fast)"
echo "audio_acf=$(sha256sum /data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml 2>/dev/null | awk '{print $1}')"
echo "=== post-props done ==="

#!/system/bin/sh
# Wait for boot completion, then apply the runtime props that the device
# init.rc would otherwise overwrite and start the mode-aware gamma watcher.
# (No settings/CLI calls here: the settings provider is not reliably ready for
# root daemons and the persisted speed-mode key is set once by install.sh.)
STORE=/data/local/hwc_fs16
exec >>"$STORE/boot-post.log" 2>&1
echo "=== boot-post ctx=$(cat /proc/self/attr/current) uptime=$(cat /proc/uptime) ==="
n=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$n" -lt 240 ]; do
    sleep 1
    n=$((n + 1))
done
echo "boot_completed=$(getprop sys.boot_completed) waited=${n}s"
sleep 3

setprop vendor.xrz.hwc.image_smoothing_suppoort 1
setprop debug.sf.eink_render 3
setprop debug.sf.eink_enhance 100
setprop debug.sf.eink.fs_gamma_x100 100
setprop debug.sf.eink.gamma16_x100 100
setprop debug.sf.eink_kernel_dither 1
setprop debug.sf.eink.out_lo_x1000 0
setprop debug.sf.eink.out_hi_x1000 1000
echo "1 1" > /sys/kernel/debug/eink_debug/anti_alias 2>/dev/null

if [ -f /data/local/tmp/hwc_fs16_gamma_watch.pid ]; then
    kill "$(cat /data/local/tmp/hwc_fs16_gamma_watch.pid)" 2>/dev/null
fi
setsid sh "$STORE/gamma-watch.sh" >/dev/null 2>&1 </dev/null &
sleep 2
# Respect the persisted speed mode if HiBreakParts already selected a mode
# (Fast 178 / Extreme 179 / Regal 180 / Hyper 183 / A2 16 / HD sleep 177 /
# CLEAN 176 / HD 256 2147483825); otherwise default Regal.
case "$(getprop vendor.xrz.global_refresh_mode)" in
    178|179|180|183|16|177|176|2147483825) ;;
    *) setprop vendor.xrz.global_refresh_mode 180 ;;
esac
sleep 1
# Trigger one full GC16 clean frame (force mode 4 + SF repaint transaction 1004)
# so the boot image matches the saved snapshot and boot ghosting is cleared.
setprop vendor.xrz.force_global_refresh_mode 4
service call SurfaceFlinger 1004 >/dev/null 2>&1
sleep 2
echo "mode=$(getprop vendor.xrz.global_refresh_mode) gamma=$(getprop debug.sf.eink.gamma16_x100) smooth=$(getprop vendor.xrz.hwc.image_smoothing_suppoort) render=$(getprop debug.sf.eink_render) aa=$(cat /sys/kernel/debug/eink_debug/anti_alias 2>/dev/null)"
echo "=== boot-post done ==="

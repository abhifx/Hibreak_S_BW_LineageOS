#!/system/bin/sh
echo $$ > /data/local/tmp/hwc_fs16_gamma_watch.pid
# Runtime mode-aware tone for the patched SF shader:
#   - fast modes (Fast/Extreme/Hyper/A2) keep raw linear luma: gamma16 = 100
#   - 16-level smoothed modes (Regal 180, HD 256 2147483825, HD 177, CLEAN 176)
#     use gamma16 = debug.sf.eink.fs_gamma_x100 (default 100 = identity/linear
#     so the 16-level test bars are not crushed; >100 adds contrast if wanted).
# The script also keeps the endpoint clip fixed in the shader (1.5% luma).
while true; do
    m=$(getprop vendor.xrz.global_refresh_mode)
    case "$m" in
        180|177|176|2147483825)
            want=$(getprop debug.sf.eink.fs_gamma_x100)
            [ -z "$want" ] && want=100
            ;;
        *)
            want=100
            ;;
    esac
    if [ "$(getprop debug.sf.eink.gamma16_x100)" != "$want" ]; then
        setprop debug.sf.eink.gamma16_x100 "$want"
    fi
    sleep 0.01
done

#!/system/bin/sh
# Escape parent service cgroup (hbdebug oneshot exits after 240s and init reaps its cgroup)
echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null || true
echo $$ > /data/local/eink_persist/gamma-watch.pid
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
    # Guard the FS16 settle pipeline against SF/ROM init resets.
    [ "$(getprop vendor.xrz.hibreak_eink_bleach)" != "235" ] && setprop vendor.xrz.hibreak_eink_bleach 235
    [ "$(getprop debug.sf.eink.white16_x1000)" != "985" ] && setprop debug.sf.eink.white16_x1000 985
    [ "$(getprop debug.sf.eink_kernel_dither)" != "0" ] && setprop debug.sf.eink_kernel_dither 0
    sleep 0.5
done

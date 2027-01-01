#!/system/bin/sh
# Escape parent service cgroup (hbdebug oneshot exits after 240s and init reaps its cgroup)
echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null || true
echo $$ > /data/local/eink_persist/gamma-watch.pid

mode_for_key() {
    case "$1" in
        hd256) echo 2147483825 ;;
        regal) echo 180 ;;
        fast) echo 178 ;;
        extreme) echo 179 ;;
        hyper) echo 183 ;;
        a2) echo 16 ;;
        reading) echo 176 ;;
        *) echo "" ;;
    esac
}

desired_mode() {
    pkg=$(dumpsys window 2>/dev/null | sed -n 's/.*mCurrentFocus=Window{[^ ]* u0 \([^/ ]*\)\/.*/\1/p' | head -n1)
    if [ -z "$pkg" ]; then
        pkg=$(dumpsys activity activities 2>/dev/null | sed -n 's/.*topResumedActivity=ActivityRecord{[^ ]* u0 \([^/ ]*\)\/.*/\1/p' | head -n1)
    fi
    val=""
    if [ -n "$pkg" ]; then
        key=$(settings get system hibreak_eink_app_speed_modes 2>/dev/null | tr ';' '\n' | sed -n "s/^${pkg}=//p" | head -n1)
        val=$(mode_for_key "$key")
        if [ -z "$val" ]; then
            prof=$(settings get system hibreak_eink_app_profiles 2>/dev/null | tr ';' '\n' | sed -n "s/^${pkg}=//p" | head -n1)
            case "$prof" in
                1) val=176 ;;
                0|2) val=179 ;;
            esac
        fi
    fi
    if [ -z "$val" ]; then
        gs=$(settings get system hibreak_eink_speed_mode 2>/dev/null)
        val=$(mode_for_key "$gs")
    fi
    if [ -z "$val" ]; then
        gp=$(settings get system hibreak_eink_profile 2>/dev/null)
        if [ "$gp" = "1" ]; then val=176; else val=179; fi
        case "$pkg" in
            com.amazon.kindle|com.google.android.apps.books|com.kobobooks.android|org.koreader.launcher|com.overdrive.mobile.android.libby|com.flyersoft.moonreader|org.readera) val=176 ;;
        esac
    fi
    echo "$val"
}

home_done=0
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
    # Direct 4-bit (16-level) pipeline: all SF e-ink shaders quantize to the 16
    # panel levels with no dithering/noise, and HWC imageSmoothing is bypassed.
    [ "$(getprop debug.sf.eink.fast_greys)" != "1" ] && setprop debug.sf.eink.fast_greys 1
    # EinkMotion's IME-held fast state can stick at Hyper 183 after the keyboard hides.
    # Keep IME-driven fast off; touch/motion frames still enter fast dynamically.
    [ "$(getprop vendor.xrz.hibreak_ime_fast)" != "0" ] && setprop vendor.xrz.hibreak_ime_fast 0
    # Current HiBreakParts APK's home fullRefresh() can poison the resting mode with
    # EinkMotion's transient Hyper 183. Turn its automatic home refresh off once the
    # settings provider answers after boot (then leave it alone).
    if [ "$home_done" = "0" ]; then
        hr=$(settings get system hibreak_home_refresh 2>/dev/null)
        if [ "$hr" = "0" ]; then
            home_done=1
        else
            settings put system hibreak_home_refresh 0 2>/dev/null
        fi
    fi

    # Repair a poisoned Hyper 183 resting mode: HiBreakParts' fullRefresh() can capture
    # the transient 183 fast mode as prevMode and restore it after its GC16 refresh.
    # Only act when the screen has produced no new kernel update for >1.2 s and no
    # finger is touching, so genuine active-motion Hyper is left alone.
    if [ "$m" = "183" ] && [ "$(getprop vendor.xrz.hibreak_touch)" != "1" ]; then
        now=$(cut -d' ' -f1 /proc/uptime)
        last=$(dmesg 2>/dev/null | grep "update image" | tail -n1 | sed 's/^\[ *//; s/\].*//')
        if [ -n "$last" ] && awk -v n="$now" -v l="$last" 'BEGIN{exit !(n-l > 1.2)}'; then
            want=$(desired_mode)
            if [ -n "$want" ] && [ "$want" != "183" ]; then
                echo "$(date +%H:%M:%S) static183 now=$now last=$last want=$want" >> /data/local/eink_persist/gamma-watch.log
                setprop vendor.xrz.global_refresh_mode "$want"
                setprop vendor.xrz.force_global_refresh_mode 4
                service call SurfaceFlinger 1004 >/dev/null 2>&1
                sleep 0.4
                setprop vendor.xrz.force_global_refresh_mode -1
                service call SurfaceFlinger 1004 >/dev/null 2>&1
                echo "$(date +%H:%M:%S) repaired got=$(getprop vendor.xrz.global_refresh_mode)" >> /data/local/eink_persist/gamma-watch.log
                sleep 0.4
                continue
            fi
        fi
    fi
    sleep 0.5
done

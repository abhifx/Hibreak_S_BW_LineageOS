#!/system/bin/sh
# Escape parent service cgroup (hbdebug oneshot exits after 240s and init reaps its cgroup)
echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null || true
STORE=/data/local/eink_persist
echo $$ > "$STORE/gamma-watch.pid"

LOG="$STORE/gamma-watch.log"
EV="$STORE/focus_event"
FWPID="$STORE/focus-watch.pid"

log() {
    echo "$(date +%H:%M:%S) $*" >> "$LOG"
}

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

# Companion activities that belong to Settings must use Settings' profile.
normalize_pkg() {
    case "$1" in
        com.android.settings.intelligence) echo com.android.settings ;;
        *) echo "$1" ;;
    esac
}

# Overlays / dialogs / IME: keep the app underneath, do not switch its mode.
is_transient_pkg() {
    case "$1" in
        ""|android|com.android.systemui|*permissioncontroller*)
            return 0 ;;
        *inputmethod*)
            return 0 ;;
    esac
    return 1
}

# Same priority as HiBreakParts' EinkPolicy:
# per-app speed mode > per-app profile > global speed mode > global/auto profile.
mode_for_package() {
    pkg="$1"
    val=""
    if [ -n "$pkg" ]; then
        key=$(settings get system hibreak_eink_app_speed_modes 2>/dev/null | tr ';' '\n' | sed -n "s/^${pkg}=//p" | head -n 1)
        val=$(mode_for_key "$key")
        if [ -z "$val" ]; then
            prof=$(settings get system hibreak_eink_app_profiles 2>/dev/null | tr ';' '\n' | sed -n "s/^${pkg}=//p" | head -n 1)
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

current_package() {
    pkg=$(dumpsys window 2>/dev/null | sed -n 's/.*mCurrentFocus=Window{[^ ]* u0 \([^/ ]*\)\/.*/\1/p' | head -n 1)
    if [ -z "$pkg" ]; then
        pkg=$(dumpsys activity activities 2>/dev/null | sed -n 's/.*topResumedActivity=ActivityRecord{[^ ]* u0 \([^/ ]*\)\/.*/\1/p' | head -n 1)
    fi
    echo "$pkg"
}

# Force a full-panel GC16 repaint, like HiBreakParts' Eink.fullRefresh().
# The caller must have set the desired resting mode first; force_global_refresh_mode=4
# is a one-shot that is cleared back to -1 afterwards.
force_gc16_clean() {
    setprop vendor.xrz.force_global_refresh_mode 4
    service call SurfaceFlinger 1004 >/dev/null 2>&1
    sleep 0.18
    service call SurfaceFlinger 1004 >/dev/null 2>&1
    sleep 0.22
    setprop vendor.xrz.force_global_refresh_mode -1
    service call SurfaceFlinger 1004 >/dev/null 2>&1
    sleep 0.18
}

start_focus_watch() {
    if [ -f "$FWPID" ]; then
        kill "$(cat "$FWPID")" 2>/dev/null || true
    fi
    : > "$EV"
    # wm_set_resumed_activity gives "package/activity" on every foreground change.
    # -T 1 skips the history backlog; the file only carries new events.
    logcat -b events -s wm_set_resumed_activity -v brief -T 1 > "$EV" 2>/dev/null &
    echo $! > "$FWPID"
}

# Apply the package's mode and repaint cleanly so no pixels from the previous app
# survive (the old-app residue bug). Called once per foreground package change.
apply_package() {
    pkg="$1"
    want=$(mode_for_package "$pkg")
    [ -z "$want" ] && return
    cur=$(getprop vendor.xrz.global_refresh_mode)
    if [ "$want" = "2147483825" ]; then dither=1; else dither=0; fi
    if [ "$want" != "$cur" ]; then
        setprop vendor.xrz.global_refresh_mode "$want"
    fi
    if [ "$(getprop vendor.xrz.gray_256_dither)" != "$dither" ]; then
        setprop vendor.xrz.gray_256_dither "$dither"
    fi
    log "switch pkg=$pkg mode=$cur->$want"
    # Optional: GC16 flash on app switch (can be flashy). Enable with: echo 1 > /data/local/eink_persist/switch_gc16
    if [ -f "$STORE/switch_gc16" ]; then
        force_gc16_clean
        log "clean pkg=$pkg mode=$(getprop vendor.xrz.global_refresh_mode)"
    fi
}

start_focus_watch
sleep 0.2
last_evt=$(tail -n 1 "$EV" 2>/dev/null)
applied_pkg=$(normalize_pkg "$(current_package)")
cand_pkg=""
cand_since=""
home_done=0
tick=0

while true; do
    tick=$((tick + 1))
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
    # Guard the 16-level pipeline against SF/ROM init resets.
    [ "$(getprop vendor.xrz.hibreak_eink_bleach)" != "235" ] && setprop vendor.xrz.hibreak_eink_bleach 235
    [ "$(getprop debug.sf.eink.white16_x1000)" != "985" ] && setprop debug.sf.eink.white16_x1000 985
    [ "$(getprop debug.sf.eink_kernel_dither)" != "0" ] && setprop debug.sf.eink_kernel_dither 0
    # 4-bit (16-level) pipeline: motion stays on the SF 16-level blue-noise shader
    # (FAST without greys -> Shader 1); static quality uses Shader 2 continuous luma
    # + HWC error diffusion.
    [ "$(getprop debug.sf.eink.fast_greys)" != "0" ] && setprop debug.sf.eink.fast_greys 0
    # EinkMotion's IME-held fast state can stick at Hyper 183 after the keyboard hides.
    [ "$(getprop vendor.xrz.hibreak_ime_fast)" != "0" ] && setprop vendor.xrz.hibreak_ime_fast 0
    # For 16-level quality modes, keep motion in 4-bit (177/HD) so frames do not
    # oscillate between 1-bit Hyper and 4-bit settle (which looks like midtone speckle).
    # 1-bit speed modes (fast/extreme/hyper/a2) keep Hyper motion for 60fps.
    case "$m" in
        176|177|180|2147483825) want_motion=177 ;;
        *) want_motion=183 ;;
    esac
    [ "$(getprop debug.sf.eink_motion.mode)" != "$want_motion" ] && setprop debug.sf.eink_motion.mode "$want_motion"
    [ "$(getprop debug.sf.eink_motion)" != "1" ] && setprop debug.sf.eink_motion 1
    # Current HiBreakParts APK's home fullRefresh() can poison the resting mode with
    # EinkMotion's transient Hyper 183. Turn its automatic home refresh off once
    # the settings provider answers after boot (then leave it alone).
    if [ "$home_done" = "0" ]; then
        hr=$(settings get system hibreak_home_refresh 2>/dev/null)
        if [ "$hr" = "0" ]; then
            home_done=1
        else
            settings put system hibreak_home_refresh 0 2>/dev/null
        fi
    fi

    # Keep the logcat focus watcher alive.
    wp=$(cat "$FWPID" 2>/dev/null)
    if [ -z "$wp" ] || ! kill -0 "$wp" 2>/dev/null; then
        start_focus_watch
        sleep 0.2
        last_evt=$(tail -n 1 "$EV" 2>/dev/null)
    fi

    # Per-app switching: act after the new foreground package is stable and no
    # finger is down, then apply its mode and do one clean GC16 repaint.
    evt=$(tail -n 1 "$EV" 2>/dev/null)
    if [ -n "$evt" ] && [ "$evt" != "$last_evt" ]; then
        last_evt="$evt"
        pkg=$(printf '%s\n' "$evt" | sed -n 's/.*wm_set_resumed_activity.*\[[^,]*,\([^/]*\)\/.*/\1/p')
        pkg=$(normalize_pkg "$pkg")
        if [ -n "$pkg" ] && ! is_transient_pkg "$pkg"; then
            cand_pkg="$pkg"
            cand_since=$(cut -d' ' -f1 /proc/uptime)
        fi
    fi
    if [ -n "$cand_pkg" ]; then
        now=$(cut -d' ' -f1 /proc/uptime)
        if awk -v n="$now" -v c="$cand_since" 'BEGIN{exit !(n-c >= 0.45)}'; then
            if [ "$(getprop vendor.xrz.hibreak_touch)" = "1" ] || [ "$(getprop vendor.xrz.hibreak_sleep)" = "true" ]; then
                cand_since="$now"
            else
                pkg="$cand_pkg"
                cand_pkg=""
                want=$(mode_for_package "$pkg")
                cur=$(getprop vendor.xrz.global_refresh_mode)
                if [ "$pkg" != "$applied_pkg" ] || [ "$cur" != "$want" ]; then
                    applied_pkg="$pkg"
                    apply_package "$pkg"
                    continue
                fi
            fi
        fi
    fi

    # Repair a poisoned Hyper 183 resting mode: HiBreakParts' fullRefresh() can capture
    # the transient 183 fast mode as prevMode and restore it after its GC16 refresh.
    # Only act when the screen has produced no new kernel update for >1.2 s and no
    # finger is touching, so genuine active-motion Hyper is left alone.
    if [ "$m" = "183" ] && [ $((tick % 3)) -eq 0 ] && [ "$(getprop vendor.xrz.hibreak_touch)" != "1" ]; then
        now=$(cut -d' ' -f1 /proc/uptime)
        last=$(dmesg 2>/dev/null | grep "update image" | tail -n1 | sed 's/^\[ *//; s/\].*//')
        if [ -n "$last" ] && awk -v n="$now" -v l="$last" 'BEGIN{exit !(n-l > 1.2)}'; then
            pkg=$(normalize_pkg "$(current_package)")
            if is_transient_pkg "$pkg"; then pkg="$applied_pkg"; fi
            want=$(mode_for_package "$pkg")
            if [ -n "$want" ] && [ "$want" != "183" ]; then
                log "static183 now=$now last=$last pkg=$pkg want=$want"
                setprop vendor.xrz.global_refresh_mode "$want"
                force_gc16_clean
                log "repaired got=$(getprop vendor.xrz.global_refresh_mode)"
                continue
            fi
        fi
    fi

    # Optional one-shot settle GC16 for 16-level quality modes (flag-controlled).
    # Fixes page-turn ghosting/speckle when auto settle doesn't fully converge 4-bit grays.
    # Enable:  echo 1 > /data/local/eink_persist/settle_gc16
    # Disable: rm -f /data/local/eink_persist/settle_gc16
    if [ -f "$STORE/settle_gc16" ] && [ $((tick % 5)) -eq 0 ] \
       && [ "$(getprop vendor.xrz.hibreak_touch)" != "1" ] \
       && [ "$(getprop vendor.xrz.hibreak_sleep)" != "true" ]; then
        case "$m" in
            176|177|180|2147483825)
                lastline=$(dmesg 2>/dev/null | grep "update image" | tail -n1)
                last=$(printf '%s\n' "$lastline" | sed 's/^\[ *//; s/\].*//')
                lastmode=$(printf '%s\n' "$lastline" | sed -n 's/.*mode=\(0x[0-9a-f]*\).*/\1/p')
                now=$(cut -d' ' -f1 /proc/uptime)
                if [ -n "$last" ] && awk -v n="$now" -v l="$last" 'BEGIN{exit !(n-l > 1.5)}'; then
                    case "$lastmode" in
                        0xb0|0xb1|0xb4)
                            lastgc=${settle_gc16_at:-0}
                            if [ "${settle_cleaned:-}" != "$last" ] && awk -v n="$now" -v g="$lastgc" 'BEGIN{exit !(n-g > 8.0)}'; then
                                settle_cleaned="$last"
                                settle_gc16_at="$now"
                                log "settle-gc16 mode=$m lastmode=$lastmode last=$last"
                                force_gc16_clean
                                # Do NOT restore global_refresh_mode (would create a new settle -> loop).
                                sleep 0.3
                                settle_cleaned=$(dmesg 2>/dev/null | grep "update image" | tail -n1 | sed 's/^\[ *//; s/\].*//')
                                log "settle-gc16 done got=$(getprop vendor.xrz.global_refresh_mode)"
                                continue
                            fi
                            ;;
                        *)
                            settle_cleaned=""
                            ;;
                    esac
                fi
                ;;
            *)
                settle_cleaned=""
                settle_gc16_at=0
                ;;
        esac
    fi

    sleep 0.2
done

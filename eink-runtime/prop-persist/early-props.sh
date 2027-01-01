#!/system/bin/sh
# Early boot e-ink property overrides (before SurfaceFlinger & Zygote start).
STORE=/data/local/eink_persist
mkdir -p "$STORE"
{
    echo "=== early-props ctx=$(cat /proc/self/attr/current 2>/dev/null) uptime=$(cat /proc/uptime) ==="
    # EinkMotion: fast scrolling in Hyper (183 / 0x11), then settle back to the
    # app's grayscale mode 300 ms after motion stops.
    setprop debug.sf.eink_motion 1
    setprop debug.sf.eink_motion.mode 183
    setprop debug.sf.eink_motion.frames 2
    setprop debug.sf.eink_motion.end_ms 300
    setprop debug.sf.eink_motion.clean_hold_ms 300
    setprop debug.sf.eink_motion.reading_bars 0
    setprop vendor.xrz.hibreak_motion_fast 1
    # IME-held fast mode can stick at Hyper 183 after the keyboard hides; keep it off.
    # Active touch/motion still switches to Hyper dynamically.
    setprop vendor.xrz.hibreak_ime_fast 0
    # Standard smooth AA glyphs (restored from pre-11:10 verified-good config).
    setprop debug.hwui.eink_glyphs 0
    echo "eink_motion=$(getprop debug.sf.eink_motion) mode=$(getprop debug.sf.eink_motion.mode) eink_glyphs=$(getprop debug.hwui.eink_glyphs) sf_pid=$(pidof surfaceflinger)"
} >"$STORE/early.log" 2>&1

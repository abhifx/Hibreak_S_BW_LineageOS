/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.content.ContentResolver;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.SystemProperties;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Control of the stock XRZ e-ink composer through its vendor properties.
 * Used by the app and by KeyHandler inside system_server, so no resource references.
 */
final class Eink {
    private static final String TAG = "HiBreakEink";
    static final String PROP_GLOBAL_MODE = "vendor.xrz.global_refresh_mode";
    private static final String PROP_FORCE_MODE = "vendor.xrz.force_global_refresh_mode";
    static final String PROP_AUTO_CLEAN = "vendor.xrz.auto_clean_enabled";
    static final String PROP_ANTI_FLICKER = "vendor.xrz.anti_flicker_enabled";
    /** Vendor composer's 256-level dither. Read by hwcomposer.mt6765.so; used by HD 256. */
    static final String PROP_DITHER = "vendor.xrz.gray_256_dither";
    /** Read by SurfaceFlinger (frameworks/native patch 0006): the fast mode while the screen
     *  moves, and while the keyboard is up. Always on (Reading scrolls and types in FAST). */
    static final String PROP_MOTION_FAST = "vendor.xrz.hibreak_motion_fast";
    static final String PROP_IME_FAST = "vendor.xrz.hibreak_ime_fast";
    // Disabled by default (see applyFixedSettings): SurfaceFlinger can keep reporting the IME
    // visible after the keyboard hides, which left EinkMotion held in Hyper 183.
    private static volatile String sRestoreMode;
    private static volatile String sRestoreDither;

    /** The logical mode/dither EinkPolicy applied, independent of EinkMotion's fast-mode transient. */
    static void setRestoreState(String mode, String dither) {
        sRestoreMode = mode;
        sRestoreDither = dither;
    }
    /** Read by SurfaceFlinger's render pass (frameworks/native 0019 + 0022): FAST (A2) draws
     *  16 greys instead of black and white dots (including while typing); the panel drives them
     *  in 35 ms passes. Always on: it is what makes Default look good. */
    static final String PROP_FAST_GREYS = "vendor.xrz.hibreak_fast_greys";
    /** The current temperature band's level map and tone curve for greys in Fast mode. */
    static final String PROP_FAST_LEVELS = "vendor.xrz.hibreak_fast_levels";
    static final String PROP_FAST_GAMMA = "vendor.xrz.hibreak_fast_gamma_x100";

    /**
     * The band of {@code maps} ("maxC:levels:gamma;...") for a battery temperature in deg C:
     * {levels, gamma}, or null for none (SurfaceFlinger's identity map and default curve).
     */
    static String[] fastGreyBand(String maps, float tempC) {
        if (TextUtils.isEmpty(maps)) return null;
        String[] last = null;
        for (String band : maps.split(";")) {
            String[] f = band.split(":");
            if (f.length != 3) continue;
            try {
                last = new String[] {f[1].trim(), f[2].trim()};
                if (tempC <= Float.parseFloat(f[0].trim())) return last;
            } catch (NumberFormatException e) {
                last = null;
            }
        }
        return last; // warmer than every band: the warmest
    }
    /** Read by SurfaceFlinger's e-ink passes: the grey levels that become black and white in the
     *  1-bit passes (typing in FAST; legacy enhancement pass). Fixed at the former "Strong": with
     *  no crush the dither punched white dots into dark-grey web text. The grey passes (Default's
     *  greys, Reading) ignore them. */
    private static final String PROP_CONTRAST_BLACK = "vendor.xrz.hibreak_contrast_black";
    private static final String PROP_CONTRAST_WHITE = "vendor.xrz.hibreak_contrast_white";
    private static final String PROP_BLEACH = "vendor.xrz.hibreak_eink_bleach";
    private static final String PROP_CRUSH = "vendor.xrz.hibreak_eink_crush";
    private static final int CONTRAST_BLACK = 0;
    private static final int CONTRAST_WHITE = 255;
    private static final int BLEACH = 255;
    private static final int CRUSH = 0;

    /** The two profiles, and the per-app extra for dark-only apps. */
    static final int PROFILE_DEFAULT = 0;
    static final int PROFILE_READING = 1;
    static final int APP_INVERTED = 2;
    /** XRZ policy mode per profile, as the stock firmware sets them. Default: FAST (0xB3, A2 with
     *  the kernel's cleanup) with SurfaceFlinger's greys, ~0.23 s. Reading: CLEAN (0xB0, GC16),
     *  page turns held into one clean refresh (frameworks/native 0021), ~0.5 s. Policy modes, not
     *  raw waveform numbers: only with them the composer keeps whole-panel updates, the kernel's
     *  fast, self-cleaning path. Never write -1 (garbage waveform). */
    private static final int[] PROFILE_MODE = {0xB3, 0xB0};
    /**
     * Advanced speed modes, the same raw composer values the stock XRZ E-ink Center uses:
     * HD 256 = 0x800000B1 (16-level grey, the vendor's 256-level dither), Regal 0xB4,
     * Fast 0xB2, Extreme 0xB3, Hyper 0xB7, A2 0x10. HD 256 does not fit a signed int,
     * so the property and the setting stay strings.
     */
    static final String SPEED_AUTO = "auto";
    static final String SPEED_HD256 = "hd256";
    static final String SPEED_REGAL = "regal";
    static final String SPEED_FAST = "fast";
    static final String SPEED_EXTREME = "extreme";
    static final String SPEED_HYPER = "hyper";
    static final String SPEED_A2 = "a2";
    /** Reading profile (CLEAN/GC16 0xB0) as an explicit per-app speed mode. */
    static final String SPEED_READING = "reading";
    static final String PROP_CLEAN_FREQ = "vendor.xrz.clean_frequency";
    private static final String SPEED_MODE_HD256_VALUE = "2147483825";
    private static final String[] SPEED_MODE_KEYS = {
            SPEED_A2, SPEED_HYPER, SPEED_EXTREME, SPEED_FAST, SPEED_HD256, SPEED_REGAL,
            SPEED_READING};
    private static final String[] SPEED_MODE_VALUES = {
            "16", "183", "179", "178", SPEED_MODE_HD256_VALUE, "180", "176"};
    /** E-readers that use Reading unless the user picked something else for them. */
    static final Set<String> READING_APPS = Set.of(
            "com.amazon.kindle",
            "com.google.android.apps.books",
            "com.kobobooks.android",
            "org.koreader.launcher",
            "com.overdrive.mobile.android.libby",
            "com.flyersoft.moonreader",
            "org.readera");
    static final String PROP_INVERT = "vendor.xrz.hibreak_eink_invert";
    private static final int WAVEFORM_GC16 = 4;
    private static final int SF_TRANSACTION_REPAINT = 1004;
    private static final java.util.concurrent.atomic.AtomicBoolean sRefreshing =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private Eink() {}

    static int clampProfile(int profile) {
        return profile == PROFILE_READING ? PROFILE_READING : PROFILE_DEFAULT;
    }

    static int getProfile(ContentResolver cr) {
        return clampProfile(Settings.System.getInt(cr, Keys.EINK_PROFILE, PROFILE_DEFAULT));
    }

    static void setProfile(ContentResolver cr, int profile) {
        Settings.System.putInt(cr, Keys.EINK_PROFILE, clampProfile(profile));
    }

    /** The composer mode for a profile (or APP_INVERTED, which is Default with inverted colours). */
    static int modeFor(int profile) {
        return PROFILE_MODE[profile == PROFILE_READING ? PROFILE_READING : PROFILE_DEFAULT];
    }

    /** The composer mode for a manual speed-mode key, or null for Auto / unknown. */
    static String speedModeValue(String key) {
        if (key == null) return null;
        for (int i = 0; i < SPEED_MODE_KEYS.length; i++) {
            if (SPEED_MODE_KEYS[i].equals(key)) return SPEED_MODE_VALUES[i];
        }
        return null;
    }

    /** A short label for the panel and subtitle, or null for Auto / unknown. */
    static String speedModeLabel(String key) {
        if (SPEED_HD256.equals(key)) return "HD 256";
        if (SPEED_REGAL.equals(key)) return "Regal";
        if (SPEED_FAST.equals(key)) return "Fast";
        if (SPEED_EXTREME.equals(key)) return "Extreme";
        if (SPEED_HYPER.equals(key)) return "Hyper";
        if (SPEED_A2.equals(key)) return "A2";
        if (SPEED_READING.equals(key)) return "Reading";
        return null;
    }

    /** One-line explanation of a speed mode for the floating panel. */
    static String speedModeHint(String key) {
        if (SPEED_A2.equals(key)) return "A2: fastest 1-bit updates, no greys.";
        if (SPEED_HYPER.equals(key)) return "Hyper: fast 1-bit updates.";
        if (SPEED_EXTREME.equals(key)) return "Extreme: everyday UI (0xB3, 16 grey).";
        if (SPEED_FAST.equals(key)) return "Fast: 16-level greys, slower updates (0xB2).";
        if (SPEED_HD256.equals(key)) return "HD 256: best greys and photos, slow.";
        if (SPEED_REGAL.equals(key)) return "Regal: smoothest greys for reading.";
        if (SPEED_READING.equals(key)) return "Reading: clean GC16 page refresh (0xB0).";
        return "Default: follows the active profile and per-app overrides.";
    }

    /** Compact badge text for the floating E bubble, or null for Auto. */
    static String speedModeShortBadge(String key) {
        if (SPEED_HD256.equals(key)) return "HD";
        if (SPEED_REGAL.equals(key)) return "RGL";
        if (SPEED_FAST.equals(key)) return "FST";
        if (SPEED_EXTREME.equals(key)) return "EXT";
        if (SPEED_HYPER.equals(key)) return "HYP";
        if (SPEED_A2.equals(key)) return "A2";
        if (SPEED_READING.equals(key)) return "READ";
        return null;
    }

    /**
     * Effective mode label for a foreground package, using the same priority as EinkPolicy:
     * per-app speed mode, then per-app profile, then global speed mode, then Auto profile.
     */
    static String effectiveModeLabel(ContentResolver cr, String pkg) {
        if (pkg != null) {
            String appSpeed = speedModeLabel(getAppSpeedModes(cr).get(pkg));
            if (appSpeed != null) return appSpeed;
            Integer own = getAppProfiles(cr).get(pkg);
            if (own != null) {
                if (own == APP_INVERTED) return "Inverted";
                return own == PROFILE_READING ? "Reading" : "Extreme";
            }
        }
        String global = speedModeLabel(Settings.System.getString(cr, Keys.EINK_SPEED_MODE));
        if (global != null) return global;
        int eff = profileFor(getAppProfiles(cr), pkg, getProfile(cr));
        if (eff == PROFILE_READING) return "Reading";
        if (eff == APP_INVERTED) return "Inverted";
        return "Extreme";
    }

    static boolean isHd256(String modeValue) {
        return SPEED_MODE_HD256_VALUE.equals(modeValue);
    }

    /** What an app runs in: its own choice, Reading for known e-readers, else the global one. */
    static int profileFor(Map<String, Integer> appProfiles, String pkg, int global) {
        if (pkg == null) return global;
        Integer own = appProfiles.get(pkg);
        if (own != null) return own;
        return READING_APPS.contains(pkg) ? PROFILE_READING : global;
    }

    static Map<String, Integer> getAppProfiles(ContentResolver cr) {
        return parseAppProfiles(Settings.System.getString(cr, Keys.EINK_APP_PROFILES));
    }

    static Map<String, Integer> parseAppProfiles(String s) {
        Map<String, Integer> profiles = new TreeMap<>();
        if (TextUtils.isEmpty(s)) return profiles;
        for (String entry : s.split(";")) {
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            try {
                int p = Integer.parseInt(entry.substring(eq + 1));
                if (p >= PROFILE_DEFAULT && p <= APP_INVERTED) profiles.put(entry.substring(0, eq), p);
            } catch (NumberFormatException e) {
                // skip
            }
        }
        return profiles;
    }

    static void putAppProfiles(ContentResolver cr, Map<String, Integer> profiles) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : profiles.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        Settings.System.putString(cr, Keys.EINK_APP_PROFILES, sb.toString());
    }

    /** Per-app speed mode overrides, "pkg=key" (key one of SPEED_MODE_KEYS). */
    static Map<String, String> getAppSpeedModes(ContentResolver cr) {
        return parseStringMap(Settings.System.getString(cr, Keys.EINK_APP_SPEED_MODES));
    }

    static Map<String, String> parseStringMap(String s) {
        Map<String, String> map = new TreeMap<>();
        if (TextUtils.isEmpty(s)) return map;
        for (String entry : s.split(";")) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq == entry.length() - 1) continue;
            map.put(entry.substring(0, eq), entry.substring(eq + 1));
        }
        return map;
    }

    static void putAppSpeedModes(ContentResolver cr, Map<String, String> modes) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : modes.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        Settings.System.putString(cr, Keys.EINK_APP_SPEED_MODES, sb.toString());
    }

    /**
     * One clean full-screen GC16 refresh that wipes ghosting and guarantees the final settled
     * frame uses the active mode's clean dither (instead of inheriting 1-bit dither=3 from Fast/
     * Extreme or stalling on a skipped static frame).
     */
    static void fullRefresh() {
        if (!sRefreshing.compareAndSet(false, true)) return;
        new Thread(() -> {
            // Restore the logical mode from EinkPolicy, not the live property: EinkMotion
            // switches it to Hyper 183 while a page turn or scroll is moving, and restoring
            // that transient would leave the panel stuck in 1-bit Hyper after this refresh.
            final String restoreMode = sRestoreMode;
            final String restoreDither = sRestoreDither;
            final String liveMode = SystemProperties.get(PROP_GLOBAL_MODE, "179");
            final String liveDither = SystemProperties.get(PROP_DITHER, "0");
            final String prevMode = restoreMode != null && !restoreMode.isEmpty()
                    ? restoreMode : liveMode;
            final String prevDither = restoreDither != null ? restoreDither : liveDither;
            final boolean wasHd = isHd256(prevMode);
            final boolean liveWasHd = isHd256(liveMode);
            try {
                // Step 1: full GC16 flash under HD256 (dither=1 / 16-level, never 1-bit dither=3).
                if (!wasHd || !liveWasHd) {
                    SystemProperties.set(PROP_DITHER, "1");
                    SystemProperties.set(PROP_GLOBAL_MODE, SPEED_MODE_HD256_VALUE);
                }
                SystemProperties.set(PROP_FORCE_MODE, Integer.toString(WAVEFORM_GC16));
                requestRepaint();
                try {
                    Thread.sleep(220);
                } catch (InterruptedException ignored) {
                }
                // Step 2: second repaint guarantees static screens never skip the clean commit.
                requestRepaint();
                try {
                    Thread.sleep(420);
                } catch (InterruptedException ignored) {
                }
                // Step 3: restore the user's active mode and settle cleanly.
                if (!wasHd || !liveWasHd) {
                    SystemProperties.set(PROP_DITHER, prevDither);
                    SystemProperties.set(PROP_GLOBAL_MODE, prevMode);
                    requestRepaint();
                }
            } finally {
                sRefreshing.set(false);
            }
        }, "HiBreakFullRefresh").start();
    }

    /**
     * Everything that used to be a switch, set the one way that works: the kernel's cleanup and
     * anti-flicker on, FAST while the screen moves, greys in FAST, and the 1-bit passes' black
     * and white levels. Doesn't touch SurfaceFlinger's colour matrix, so Android's own colour
     * transforms (colour correction, inversion) stay intact.
     * IME-driven fast mode is kept off: a stale "IME visible" after the keyboard hides left
     * EinkMotion held in Hyper 183; active touch/motion frames still enter FAST by themselves.
     */
    static void applyFixedSettings() {
        SystemProperties.set(PROP_AUTO_CLEAN, "1");
        SystemProperties.set(PROP_ANTI_FLICKER, "1");
        SystemProperties.set(PROP_MOTION_FAST, "1");
        SystemProperties.set(PROP_IME_FAST, "0");
        SystemProperties.set(PROP_FAST_GREYS, "1");
        SystemProperties.set(PROP_CONTRAST_BLACK, Integer.toString(CONTRAST_BLACK));
        SystemProperties.set(PROP_CONTRAST_WHITE, Integer.toString(CONTRAST_WHITE));
        SystemProperties.set(PROP_BLEACH, Integer.toString(BLEACH));
        SystemProperties.set(PROP_CRUSH, Integer.toString(CRUSH));
    }

    /** SurfaceFlinger's repaint transaction, so the composer commits even on a static screen. */
    static void requestRepaint() {
        IBinder sf = ServiceManager.getService("SurfaceFlinger");
        if (sf == null) return;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken("android.ui.ISurfaceComposer");
            sf.transact(SF_TRANSACTION_REPAINT, data, null, 0);
        } catch (RemoteException | SecurityException e) {
            Log.w(TAG, "repaint request failed", e);
        } finally {
            data.recycle();
        }
    }
}

/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.UserManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;

import java.io.IOException;

/**
 * E-ink friendly defaults, applied once (first start after install or wipe).
 * Version 11: dual Cold/Warm front light defaults + 3-way side key actions (Single = Refresh,
 * Double = Open E-ink Center, Long = None), preserving any previous custom warmth or key_f1.
 */
final class Defaults {
    private static final String APPLIED = Keys.PREFIX + "defaults_applied";
    private static final String APPLIED_CE = Keys.PREFIX + "defaults_ce_applied";
    private static final int VERSION = 11;
    private static final String TAG = "HiBreakDefaults";
    private static final String THEME_SETTING = "theme_customization_overlay_packages";
    private static final String CONTRAST_SETTING = "contrast_level";
    static final String HIGH_TEXT_CONTRAST = "high_text_contrast_enabled";
    static final int BOLD_WEIGHT_ADJUSTMENT = 300;
    private static final String LOCK_SCREEN_QR_SCANNER = "lock_screen_show_qr_code_scanner";
    private static final String SFPS_UNLOCK_ANYTIME = "sfps_performant_auth_enabled_v2";
    private static final String DESK_CLOCK = "com.android.deskclock";
    private static final String LEGACY_FAST_MAPS =
            "100:0,0,0,4,4,5,6,6,7,7,8,9,10,11,12,15:100";
    private static final Object CE_LOCK = new Object();
    private static boolean sUnlockReceiverRegistered;

    private Defaults() {}

    static void applyOnce(Context context) {
        ContentResolver cr = context.getContentResolver();
        int applied = Settings.System.getInt(cr, APPLIED, 0);
        if (applied < VERSION) {
            if (applied < 2) {
                Settings.Secure.putString(cr, THEME_SETTING,
                        "{\"android.theme.customization.theme_style\":\"MONOCHROMATIC\"}");
            }
            if (applied < 6) {
                Settings.Secure.putInt(cr, HIGH_TEXT_CONTRAST, 0);
            }
            if (applied < 7) {
                Settings.Global.putFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                Settings.Global.putFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, 1f);
                Settings.Global.putFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f);
                Settings.Secure.putFloat(cr, CONTRAST_SETTING, 1f);
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
                Settings.Secure.putInt(cr, Settings.Secure.WAKE_GESTURE_ENABLED, 0);
                Settings.Secure.putInt(cr, LOCK_SCREEN_QR_SCANNER, 0);
                Settings.Secure.putInt(cr, SFPS_UNLOCK_ANYTIME, 1);
            }
            if (applied < 8) {
                java.util.Map<String, Integer> profiles = Eink.getAppProfiles(cr);
                if (!profiles.containsKey(DESK_CLOCK)) {
                    profiles.put(DESK_CLOCK, Eink.APP_INVERTED);
                    Eink.putAppProfiles(cr, profiles);
                }
            }
            if (applied < 9) {
                Settings.Secure.putInt(cr, Settings.Secure.FONT_WEIGHT_ADJUSTMENT, 0);
            }
            if (applied < 10) {
                migrateToProfiles(cr);
            }
            if (applied < 11) {
                migrateDualLightAndKeys(cr);
            }
            Settings.System.putInt(cr, APPLIED, VERSION);
        }

        int ce = Settings.System.getInt(cr, APPLIED_CE, -1);
        if (ce < 0) {
            ce = applied >= 5 ? 2 : 0;
            if (ce > 0) Settings.System.putInt(cr, APPLIED_CE, ce);
        }
        if (ce < 2) {
            UserManager um = context.getSystemService(UserManager.class);
            if (um != null && um.isUserUnlocked()) {
                applyCeDefaults(context);
            } else {
                retryWhenUnlocked(context);
            }
        }
    }

    private static void migrateDualLightAndKeys(ContentResolver cr) {
        if (Settings.System.getString(cr, Keys.FRONTLIGHT_COLD) == null
                && Settings.System.getString(cr, Keys.FRONTLIGHT_WARM) == null) {
            String legacyWarmth = Settings.System.getString(cr, Keys.FRONTLIGHT_WARMTH);
            if (legacyWarmth != null) {
                int w = Settings.System.getInt(cr, Keys.FRONTLIGHT_WARMTH, Keys.DEFAULT_WARMTH);
                w = Math.max(0, Math.min(100, w));
                int cold = Math.round(70 * Math.min(1f, (100 - w) / 50f));
                int warm = Math.round(70 * Math.min(1f, w / 50f));
                Settings.System.putInt(cr, Keys.FRONTLIGHT_COLD, cold);
                Settings.System.putInt(cr, Keys.FRONTLIGHT_WARM, warm);
            } else {
                Settings.System.putInt(cr, Keys.FRONTLIGHT_COLD, Keys.DEFAULT_COLD);
                Settings.System.putInt(cr, Keys.FRONTLIGHT_WARM, Keys.DEFAULT_WARM);
            }
        }
        if (Settings.System.getString(cr, Keys.KEY_F1_SINGLE) == null) {
            String legacyF1 = Settings.System.getString(cr, Keys.KEY_F1);
            Settings.System.putString(cr, Keys.KEY_F1_SINGLE,
                    legacyF1 != null && !legacyF1.isEmpty() ? legacyF1 : Keys.DEFAULT_KEY_F1_SINGLE);
        }
        if (Settings.System.getString(cr, Keys.KEY_F1_DOUBLE) == null) {
            Settings.System.putString(cr, Keys.KEY_F1_DOUBLE, Keys.DEFAULT_KEY_F1_DOUBLE);
        }
        if (Settings.System.getString(cr, Keys.KEY_F1_LONG) == null) {
            Settings.System.putString(cr, Keys.KEY_F1_LONG, Keys.DEFAULT_KEY_F1_LONG);
        }
    }

    private static void migrateToProfiles(ContentResolver cr) {
        if (LEGACY_FAST_MAPS.equals(Settings.System.getString(cr, Keys.EINK_FAST_MAPS))) {
            Settings.System.putString(cr, Keys.EINK_FAST_MAPS, null);
        }
        int mode = Settings.System.getInt(cr, Keys.LEGACY_EINK_MODE, 0);
        if (Settings.System.getString(cr, Keys.EINK_PROFILE) == null) {
            Eink.setProfile(cr, mode == 1 || mode == 2 ? Eink.PROFILE_READING : Eink.PROFILE_DEFAULT);
        }
        String legacy = Settings.System.getString(cr, Keys.LEGACY_EINK_APP_MODES);
        if (legacy == null || legacy.isEmpty()) return;
        java.util.Map<String, Integer> profiles = Eink.getAppProfiles(cr);
        for (String entry : legacy.split(";")) {
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String pkg = entry.substring(0, eq);
            int old;
            try {
                old = Integer.parseInt(entry.substring(eq + 1));
            } catch (NumberFormatException e) {
                continue;
            }
            int profile = old == 4 ? Eink.APP_INVERTED
                    : (old == 1 || old == 2) ? Eink.PROFILE_READING : Eink.PROFILE_DEFAULT;
            profiles.putIfAbsent(pkg, profile);
        }
        Eink.putAppProfiles(cr, profiles);
    }

    private static void applyCeDefaults(Context context) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            synchronized (CE_LOCK) {
                ContentResolver cr = app.getContentResolver();
                int ce = Settings.System.getInt(cr, APPLIED_CE, 0);
                if (ce < 1) {
                    applyWhiteWallpaper(app);
                    Settings.System.putInt(cr, APPLIED_CE, 1);
                    ce = 1;
                }
                if (ce < 2) {
                    setThemedIcons(app);
                    Settings.System.putInt(cr, APPLIED_CE, 2);
                }
            }
        }, "HiBreakDefaultsCe").start();
    }

    private static void retryWhenUnlocked(Context context) {
        synchronized (CE_LOCK) {
            if (sUnlockReceiverRegistered) return;
            sUnlockReceiverRegistered = true;
        }
        Context app = context.getApplicationContext();
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                try {
                    app.unregisterReceiver(this);
                } catch (IllegalArgumentException ignored) {
                    return;
                }
                applyCeDefaults(app);
            }
        };
        app.registerReceiver(receiver, new IntentFilter(Intent.ACTION_USER_UNLOCKED),
                Context.RECEIVER_NOT_EXPORTED);
        UserManager um = app.getSystemService(UserManager.class);
        if (um != null && um.isUserUnlocked()) {
            try {
                app.unregisterReceiver(receiver);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            applyCeDefaults(app);
        }
    }

    static boolean setThemedIcons(Context context) {
        ContentValues values = new ContentValues();
        values.put("boolean_value", true);
        try {
            return context.getContentResolver().update(
                    Uri.parse("content://com.android.launcher3.grid_control/set_icon_themed"),
                    values, null, null) > 0;
        } catch (RuntimeException e) {
            Log.w(TAG, "enabling themed icons failed", e);
            return false;
        }
    }

    private static void applyWhiteWallpaper(Context app) {
        DisplayMetrics dm = app.getResources().getDisplayMetrics();
        Bitmap white = Bitmap.createBitmap(Math.max(1, dm.widthPixels),
                Math.max(1, dm.heightPixels), Bitmap.Config.ARGB_8888);
        white.eraseColor(Color.WHITE);
        try {
            WallpaperManager.getInstance(app).setBitmap(white, null, true,
                    WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "setting the white wallpaper failed", e);
        } finally {
            white.recycle();
        }
    }
}

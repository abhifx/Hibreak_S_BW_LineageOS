/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.ActivityTaskManager;
import android.app.KeyguardManager;
import android.app.TaskStackListener;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Log;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Applies the e-ink profile to the composer: the global profile (Default or Reading), overridden
 * per app while that app's task is in front, and the fixed settings (Eink.applyFixedSettings)
 * that used to be switches. Full refreshes happen only when asked (Refresh tile, side key,
 * Keys.EINK_REFRESH_REQUEST), never automatically: the owner wants no unasked flashes (2026-11-23),
 * although white areas get darker over app switches without one (scripts/eink-bench/ghost.py).
 */
class EinkPolicy {
    private static final String TAG = "HiBreakEinkPolicy";

    private final Context mContext;
    private final ContentResolver mResolver;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private PowerManager mPowerManager;
    private KeyguardManager mKeyguardManager;
    private String mTopPackage;
    private String mHomePackage;
    private String mAppliedValue;
    private boolean mAppliedInvert;
    private String mAppliedDither;
    // Battery temperature (deg C) the fast-grey band was last picked for; NaN = not known yet.
    private float mBatteryTemp = Float.NaN;
    private float mBandTemp = Float.NaN;
    private String mAppliedFastBand;
    private String mCachedAppProfilesRaw;
    private Map<String, Integer> mAppProfiles = Collections.emptyMap();
    private String mCachedAppSpeedRaw;
    private Map<String, String> mAppSpeedModes = Collections.emptyMap();
    private final Runnable mUpdateTop = this::updateTopPackage;

    EinkPolicy(Context context) {
        mContext = context;
        mResolver = context.getContentResolver();
    }

    void start() {
        mPowerManager = mContext.getSystemService(PowerManager.class);
        mKeyguardManager = mContext.getSystemService(KeyguardManager.class);
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        android.content.pm.ResolveInfo ri =
                mContext.getPackageManager().resolveActivity(home, 0);
        mHomePackage = ri != null && ri.activityInfo != null
                ? ri.activityInfo.packageName : null;
        ContentObserver observer = new ContentObserver(mHandler) {
            @Override
            public void onChange(boolean selfChange) {
                applyAll();
            }
        };
        for (String key : new String[] {Keys.EINK_PROFILE, Keys.EINK_APP_PROFILES,
                Keys.EINK_APP_SPEED_MODES, Keys.EINK_SPEED_MODE, Keys.EINK_FAST_MAPS,
                Keys.EINK_CLEAN_FREQUENCY}) {
            mResolver.registerContentObserver(Settings.System.getUriFor(key), false, observer);
        }
        try {
            ActivityTaskManager.getService().registerTaskStackListener(new TaskStackListener() {
                @Override
                public void onTaskStackChanged() {
                    mHandler.removeCallbacks(mUpdateTop);
                    mHandler.post(mUpdateTop);
                }
            });
        } catch (RemoteException e) {
            Log.e(TAG, "registerTaskStackListener failed", e);
        }
        mResolver.registerContentObserver(Settings.System.getUriFor(Keys.EINK_REFRESH_REQUEST),
                false, new ContentObserver(mHandler) {
                    @Override
                    public void onChange(boolean selfChange) {
                        if (mPowerManager != null && !mPowerManager.isInteractive()) return;
                        Eink.fullRefresh();
                    }
                });
        // Sleep/wake and unlock: re-evaluate per-app inversion so an inverted foreground app
        // (e.g. Clock) never inverts the sleep screen or lock screen.
        // Default's greys drift with the panel's temperature (the kernel's synthesised A2 table
        // is the same from 12 deg C up, the panel isn't): follow the battery temperature, which
        // is one of the two the kernel picks its waveform by.
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                int t = intent.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,
                        Integer.MIN_VALUE);
                if (t == Integer.MIN_VALUE) return;
                mBatteryTemp = t / 10f;
                applyFastGreyBand();
            }
        }, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        IntentFilter power = new IntentFilter(Intent.ACTION_USER_PRESENT);
        power.addAction(Intent.ACTION_SCREEN_ON);
        power.addAction(Intent.ACTION_SCREEN_OFF);
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                applyMode();
            }
        }, power, Context.RECEIVER_NOT_EXPORTED);
        // E-ink cannot animate usefully: window/transition scales default to 0 from the
        // SettingsProviderHiBreak overlay, but animator_duration_scale has no provider
        // default resource, so seed it once (system uid) if it was never set.
        if (Settings.Global.getString(mResolver, Settings.Global.ANIMATOR_DURATION_SCALE) == null) {
            Settings.Global.putFloat(mResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f);
        }
        Eink.applyFixedSettings();
        updateTopPackage();
        applyAll();
    }

    private void updateTopPackage() {
        final String pkg;
        try {
            ActivityTaskManager.RootTaskInfo info =
                    ActivityTaskManager.getService().getFocusedRootTaskInfo();
            pkg = (info != null && info.topActivity != null)
                    ? info.topActivity.getPackageName() : null;
        } catch (RemoteException e) {
            Log.w(TAG, "getFocusedRootTaskInfo failed", e);
            return;
        }
        if (!Objects.equals(pkg, mTopPackage)) {
            mTopPackage = pkg;
            applyMode();
            if (pkg != null && pkg.equals(mHomePackage)
                    && Settings.System.getInt(mResolver, Keys.HOME_REFRESH, 1) != 0) {
                // Coming back to the launcher leaves the home screen ghosted by the apps'
                // leftovers (measured: fast-mode residue survives the switch). One clean
                // refresh per landing clears it.
                mHandler.postDelayed(Eink::fullRefresh, 250);
            }
        }
    }

    private void applyFastGreyBand() {
        if (Float.isNaN(mBatteryTemp)) return;
        // 0.5 deg C of hysteresis against flapping at a band edge
        float t = (!Float.isNaN(mBandTemp) && Math.abs(mBatteryTemp - mBandTemp) < 0.5f)
                ? mBandTemp : mBatteryTemp;
        String maps = Settings.System.getString(mResolver, Keys.EINK_FAST_MAPS);
        String[] band = Eink.fastGreyBand(maps != null ? maps : Keys.DEFAULT_FAST_MAPS, t);
        String key = band == null ? "" : band[0] + "/" + band[1];
        mBandTemp = t;
        if (key.equals(mAppliedFastBand)) return;
        mAppliedFastBand = key;
        SystemProperties.set(Eink.PROP_FAST_LEVELS, band == null ? "" : band[0]);
        SystemProperties.set(Eink.PROP_FAST_GAMMA, band == null ? "" : band[1]);
        Eink.requestRepaint();
    }

    private Map<String, Integer> getCachedAppProfiles() {
        String raw = Settings.System.getString(mResolver, Keys.EINK_APP_PROFILES);
        if (mCachedAppProfilesRaw == null || !Objects.equals(raw, mCachedAppProfilesRaw)) {
            mCachedAppProfilesRaw = raw;
            mAppProfiles = Eink.parseAppProfiles(raw);
        }
        return mAppProfiles;
    }

    private Map<String, String> getCachedAppSpeedModes() {
        String raw = Settings.System.getString(mResolver, Keys.EINK_APP_SPEED_MODES);
        if (mCachedAppSpeedRaw == null || !Objects.equals(raw, mCachedAppSpeedRaw)) {
            mCachedAppSpeedRaw = raw;
            mAppSpeedModes = Eink.parseStringMap(raw);
        }
        return mAppSpeedModes;
    }

    private void applyAll() {
        applyFastGreyBand();
        applyCleanFrequency();
        applyMode();
    }

    private void applyCleanFrequency() {
        int freq = Settings.System.getInt(mResolver, Keys.EINK_CLEAN_FREQUENCY, 10);
        freq = Math.max(0, Math.min(100, freq));
        SystemProperties.set(Eink.PROP_CLEAN_FREQ, Integer.toString(freq));
    }

    private void applyMode() {
        // Priority: per-app speed mode > per-app profile (e.g. inverted dark app) >
        // global speed mode > Auto profile (known e-reader Reading else global profile).
        String globalSpeed = Eink.speedModeValue(
                Settings.System.getString(mResolver, Keys.EINK_SPEED_MODE));
        String appSpeed = mTopPackage != null ? getCachedAppSpeedModes().get(mTopPackage) : null;
        String appSpeedValue = Eink.speedModeValue(appSpeed);
        Integer ownProfile = mTopPackage != null ? getCachedAppProfiles().get(mTopPackage) : null;
        String value;
        boolean invert = false;
        if (appSpeedValue != null) {
            value = appSpeedValue;
        } else if (ownProfile != null) {
            invert = ownProfile == Eink.APP_INVERTED;
            if (invert && ((mPowerManager != null && !mPowerManager.isInteractive())
                    || (mKeyguardManager != null && mKeyguardManager.isKeyguardLocked()))) {
                // Never invert the sleep screen or lock screen when an inverted app (e.g. Clock)
                // happens to be in the foreground.
                invert = false;
            }
            value = Integer.toString(Eink.modeFor(ownProfile));
        } else if (globalSpeed != null) {
            value = globalSpeed;
        } else {
            int profile = Eink.profileFor(getCachedAppProfiles(), mTopPackage,
                    Eink.getProfile(mResolver));
            invert = profile == Eink.APP_INVERTED;
            if (invert && ((mPowerManager != null && !mPowerManager.isInteractive())
                    || (mKeyguardManager != null && mKeyguardManager.isKeyguardLocked()))) {
                invert = false;
            }
            value = Integer.toString(Eink.modeFor(profile));
        }
        // HD 256 is the 16-level grey mode; its apparent 256 levels come from the vendor
        // composer's dither, which the other modes do not want (the SF pass already dithers).
        String dither = Eink.isHd256(value) ? "1" : "0";
        // Remember the logical target for fullRefresh(); the live property may be EinkMotion's
        // transient Hyper 183 while a scroll or page turn is moving.
        Eink.setRestoreState(value, dither);
        boolean valueChanged = !value.equals(mAppliedValue);
        boolean invertChanged = mAppliedValue == null || invert != mAppliedInvert;
        boolean ditherChanged = !dither.equals(mAppliedDither);
        if (!valueChanged && !invertChanged && !ditherChanged) return;
        mAppliedValue = value;
        mAppliedInvert = invert;
        mAppliedDither = dither;
        if (invertChanged) SystemProperties.set(Eink.PROP_INVERT, invert ? "1" : "0");
        if (ditherChanged) SystemProperties.set(Eink.PROP_DITHER, dither);
        if (valueChanged) SystemProperties.set(Eink.PROP_GLOBAL_MODE, value);
        Eink.requestRepaint();
    }
}

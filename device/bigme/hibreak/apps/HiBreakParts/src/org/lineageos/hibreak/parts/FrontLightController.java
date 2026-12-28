/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import java.io.FileWriter;
import java.io.IOException;

/**
 * Drives the LM3630A Cold & Warm front light channels from independent Cold and Warm user
 * sliders (hibreak_frontlight_cold / hibreak_frontlight_warm, 0..100).
 *
 * - Both channels follow a perceptual power curve (pos^1.5) so low night levels are finely spaced.
 * - Whenever the phone sleeps or frontlight is disabled, both channels turn completely off.
 * - In Auto-Brightness mode (SCREEN_BRIGHTNESS_MODE_AUTOMATIC), ambient light scales both
 *   channels smoothly by the inverse e-ink gain (brighter in dark rooms, off in bright daylight)
 *   while preserving the Cold/Warm ratio set by the user.
 */
class FrontLightController implements DisplayManager.DisplayListener, SensorEventListener {
    private static final String TAG = "HiBreakFrontLight";
    private static final String DIR = "/sys/devices/platform/11009000.i2c2/i2c-2/2-0036/";
    private static final String COLD = DIR + "lm3630a_cold_light";
    private static final String WARM = DIR + "lm3630a_warm_light";
    private static final int MAX = 255;

    private static final float[] AUTO_LUX = {0f, 10f, 100f, 1000f, 5000f, 20000f, 60000f};
    private static final float[] AUTO_GAIN = {1.6f, 1.5f, 1.25f, 1f, 0.7f, 0.3f, 0f};
    private static final String PROP_AUTO_LUX = "debug.hibreak.frontlight.auto_lux";
    private static final String PROP_AUTO_GAIN = "debug.hibreak.frontlight.auto_gain";
    private static final long LUX_DARKER_MS = 1000;
    private static final long LUX_BRIGHTER_MS = 2500;
    private static final long LUX_TICK_MS = 200;
    private static final long RAMP_STEP_MS = 40;

    private final Context mContext;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private DisplayManager mDisplayManager;
    private PowerManager mPowerManager;
    private SensorManager mSensorManager;
    private Sensor mLightSensor;
    private boolean mSensorRegistered;

    private float mLux = -1f;
    private long mLuxTime;
    private float mRawLux = -1f;
    private boolean mFreshSensor;

    private int mLastCold = -1;
    private int mLastWarm = -1;
    private int mLastUserCold = -1;
    private int mLastUserWarm = -1;
    private int mLastScreenBrightness = -1;

    private int mTargetCold = 0;
    private int mTargetWarm = 0;
    private int mCurCold = 0;
    private int mCurWarm = 0;
    private boolean mWasOn;

    private final Runnable mRampStep = this::rampStep;
    private final Runnable mLuxTick = this::luxTick;

    FrontLightController(Context context) {
        mContext = context;
    }

    void start() {
        mDisplayManager = mContext.getSystemService(DisplayManager.class);
        mPowerManager = mContext.getSystemService(PowerManager.class);

        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                update();
            }
        }, filter, null, mHandler, Context.RECEIVER_NOT_EXPORTED);

        mSensorManager = mContext.getSystemService(SensorManager.class);
        if (mSensorManager != null) {
            mLightSensor = mSensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        }
        mDisplayManager.registerDisplayListener(this, mHandler,
                DisplayManager.EVENT_TYPE_DISPLAY_CHANGED | DisplayManager.EVENT_TYPE_DISPLAY_STATE);

        ContentObserver observer = new ContentObserver(mHandler) {
            @Override
            public void onChange(boolean selfChange) {
                update();
            }
        };
        mContext.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Keys.FRONTLIGHT_COLD), false, observer);
        mContext.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Keys.FRONTLIGHT_WARM), false, observer);
        mContext.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Keys.FRONTLIGHT_ENABLED), false, observer);
        mContext.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE), false,
                observer);
        // The Quick Settings / Settings brightness slider drives both front light channels;
        // the separate Cold and Warm sliders trim each channel afterwards.
        mLastScreenBrightness = readScreenBrightness();
        mContext.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false,
                new ContentObserver(mHandler) {
                    @Override
                    public void onChange(boolean selfChange) {
                        onScreenBrightnessChanged();
                    }
                });
        update();
    }

    private int readScreenBrightness() {
        return Settings.System.getInt(mContext.getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS, 0);
    }

    private void onScreenBrightnessChanged() {
        int value = readScreenBrightness();
        if (value == mLastScreenBrightness) return;
        mLastScreenBrightness = value;
        int pct = screenBrightnessPercent(value);
        ContentResolver cr = mContext.getContentResolver();
        if (pct > 0 && Settings.System.getInt(cr, Keys.FRONTLIGHT_ENABLED, 1) == 0) {
            Settings.System.putInt(cr, Keys.FRONTLIGHT_ENABLED, 1);
        }
        Settings.System.putInt(cr, Keys.FRONTLIGHT_COLD, pct);
        Settings.System.putInt(cr, Keys.FRONTLIGHT_WARM, pct);
    }

    /** Hybrid Log Gamma slider position of SCREEN_BRIGHTNESS (0..255), in percent. */
    private static int screenBrightnessPercent(int value) {
        if (value <= 0) return 0;
        float normalized = Math.min(1f, value / 255f) * 12f;
        float gamma = normalized <= 1f
                ? (float) Math.sqrt(normalized) * 0.5f
                : (float) (0.17883277 * Math.log(normalized - 0.28466892) + 0.55991073);
        return Math.max(0, Math.min(100, Math.round(gamma * 100f)));
    }

    @Override
    public void onDisplayAdded(int displayId) {}

    @Override
    public void onDisplayRemoved(int displayId) {}

    @Override
    public void onDisplayChanged(int displayId) {
        if (displayId == Display.DEFAULT_DISPLAY) update();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.values == null || event.values.length == 0
                || !Float.isFinite(event.values[0])) {
            return;
        }
        float newLux = Math.max(0f, event.values[0]);
        long now = SystemClock.uptimeMillis();
        if (mLux < 0f || mFreshSensor) {
            mFreshSensor = false;
            mRawLux = newLux;
            mLux = newLux;
            mLuxTime = now;
        } else {
            smoothLux(now);
            mRawLux = newLux;
        }
        update();
        scheduleLuxTick();
    }

    private void smoothLux(long now) {
        long dt = Math.max(0L, now - mLuxTime);
        mLuxTime = now;
        if (dt == 0L || mRawLux < 0f) return;
        if (Math.abs(Math.log1p(mRawLux) - Math.log1p(mLux)) <= 0.02) {
            mLux = mRawLux;
            return;
        }
        long tc = mRawLux < mLux ? LUX_DARKER_MS : LUX_BRIGHTER_MS;
        double k = 1.0 - Math.exp(-dt / (double) tc);
        double cur = Math.log1p(mLux);
        cur += (Math.log1p(mRawLux) - cur) * k;
        mLux = (float) Math.expm1(cur);
        if (Math.abs(Math.log1p(mRawLux) - Math.log1p(mLux)) <= 0.02) {
            mLux = mRawLux;
        }
    }

    private void scheduleLuxTick() {
        mHandler.removeCallbacks(mLuxTick);
        if (mSensorRegistered && Math.abs(Math.log1p(mRawLux) - Math.log1p(mLux)) > 0.02) {
            mHandler.postDelayed(mLuxTick, LUX_TICK_MS);
        }
    }

    private void luxTick() {
        if (!mSensorRegistered || mRawLux < 0f) return;
        smoothLux(SystemClock.uptimeMillis());
        update();
        scheduleLuxTick();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    static int getCold(Context context) {
        int v = Settings.System.getInt(context.getContentResolver(), Keys.FRONTLIGHT_COLD,
                Keys.DEFAULT_COLD);
        return Math.max(0, Math.min(100, v));
    }

    static int getWarm(Context context) {
        int v = Settings.System.getInt(context.getContentResolver(), Keys.FRONTLIGHT_WARM,
                Keys.DEFAULT_WARM);
        return Math.max(0, Math.min(100, v));
    }

    static int getWarmth(Context context) {
        int cold = getCold(context);
        int warm = getWarm(context);
        int sum = cold + warm;
        if (sum <= 0) return Keys.DEFAULT_WARMTH;
        return Math.round(100f * warm / sum);
    }

    private boolean isAutoMode() {
        return mLightSensor != null && Settings.System.getInt(mContext.getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
    }

    private void setSensorEnabled(boolean enabled) {
        if (enabled == mSensorRegistered) return;
        if (enabled) {
            mFreshSensor = true;
            mSensorRegistered = mSensorManager.registerListener(this, mLightSensor,
                    SensorManager.SENSOR_DELAY_NORMAL, mHandler);
        } else {
            mSensorManager.unregisterListener(this);
            mSensorRegistered = false;
            mHandler.removeCallbacks(mLuxTick);
        }
    }

    private static int channelLevel(int pct, float gain) {
        if (pct <= 1 || gain <= 0f) return 0;
        float pos = pct / 100f;
        float slider = 1 + (MAX - 1) * (float) Math.pow(pos, 1.5);
        int level = Math.round(slider * gain);
        return Math.max(1, Math.min(MAX, level));
    }

    private void update() {
        Display display = mDisplayManager.getDisplay(Display.DEFAULT_DISPLAY);
        boolean enabled = Settings.System.getInt(mContext.getContentResolver(),
                Keys.FRONTLIGHT_ENABLED, 1) != 0;
        boolean on = enabled && display != null && display.getState() == Display.STATE_ON
                && mPowerManager.isInteractive();
        boolean auto = isAutoMode();
        setSensorEnabled(on && auto);

        int userCold = getCold(mContext);
        int userWarm = getWarm(mContext);
        boolean sliderChanged = userCold != mLastUserCold || userWarm != mLastUserWarm;
        mLastUserCold = userCold;
        mLastUserWarm = userWarm;

        int cold = 0;
        int warm = 0;
        if (on) {
            float gain = auto && mLux >= 0f ? autoGain(mLux) : 1f;
            cold = channelLevel(userCold, gain);
            warm = channelLevel(userWarm, gain);
        }

        boolean wasOn = mWasOn;
        mWasOn = on;
        if (!on) {
            // Sleep or frontlight off: both channels off at once.
            mHandler.removeCallbacks(mRampStep);
            mTargetCold = 0;
            mTargetWarm = 0;
            applyChannels(0, 0);
            return;
        }
        if (wasOn && !sliderChanged && cold == mTargetCold && warm == mTargetWarm) {
            return;
        }
        if (wasOn && auto && !sliderChanged
                && Math.abs(cold - mTargetCold) < 3 && Math.abs(warm - mTargetWarm) < 3
                && (cold == 0) == (mTargetCold == 0)
                && (warm == 0) == (mTargetWarm == 0)) {
            return;
        }
        // Ramp to every new level, including turning on from off: both channels
        // start dim and climb gradually to the requested brightness.
        mTargetCold = cold;
        mTargetWarm = warm;
        mHandler.removeCallbacks(mRampStep);
        rampStep();
    }

    private void rampStep() {
        if (mCurCold == mTargetCold && mCurWarm == mTargetWarm) return;
        int nextCold = stepTowards(mCurCold, mTargetCold);
        int nextWarm = stepTowards(mCurWarm, mTargetWarm);
        applyChannels(nextCold, nextWarm);
        if (mCurCold != mTargetCold || mCurWarm != mTargetWarm) {
            mHandler.postDelayed(mRampStep, RAMP_STEP_MS);
        }
    }

    private static int stepTowards(int current, int target) {
        if (current == target) return current;
        int diff = target - current;
        int step = Integer.signum(diff) * Math.max(1, Math.abs(diff) / 6);
        return current + step;
    }

    static float autoGain(float lux) {
        float[] xs = parseList(SystemProperties.get(PROP_AUTO_LUX), AUTO_LUX, true);
        float[] ys = parseList(SystemProperties.get(PROP_AUTO_GAIN), AUTO_GAIN, false);
        if (xs.length != ys.length) {
            xs = AUTO_LUX;
            ys = AUTO_GAIN;
        }
        if (lux <= xs[0]) return Math.max(0f, ys[0]);
        for (int i = 1; i < xs.length; i++) {
            if (lux < xs[i]) {
                double a = Math.log1p(xs[i - 1]);
                double b = Math.log1p(xs[i]);
                float t = b > a ? (float) ((Math.log1p(lux) - a) / (b - a)) : 1f;
                return Math.max(0f, ys[i - 1] + (ys[i] - ys[i - 1]) * t);
            }
        }
        return Math.max(0f, ys[ys.length - 1]);
    }

    private static float[] parseList(String text, float[] def, boolean monotonicNonNegative) {
        if (text == null || text.isEmpty()) return def;
        String[] parts = text.split(",");
        if (parts.length == 0) return def;
        float[] out = new float[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                float v = Float.parseFloat(parts[i].trim());
                if (!Float.isFinite(v)) return def;
                if (monotonicNonNegative && (v < 0f || (i > 0 && v <= out[i - 1]))) return def;
                out[i] = v;
            }
        } catch (NumberFormatException e) {
            return def;
        }
        return out;
    }

    private void applyChannels(int cold, int warm) {
        mCurCold = cold;
        mCurWarm = warm;
        if (cold != mLastCold && write(COLD, cold)) {
            mLastCold = cold;
        }
        if (warm != mLastWarm && write(WARM, warm)) {
            mLastWarm = warm;
        }
    }

    private static boolean write(String path, int value) {
        try (FileWriter w = new FileWriter(path)) {
            w.write(Integer.toString(value));
            return true;
        } catch (IOException e) {
            Log.e(TAG, "write " + path + " failed", e);
            return false;
        }
    }
}

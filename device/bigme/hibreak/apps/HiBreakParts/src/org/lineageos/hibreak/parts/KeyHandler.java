/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.app.StatusBarManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import com.android.internal.os.BackgroundThread;
import com.android.internal.os.DeviceKeyHandler;

/**
 * Extra hardware side key of the built-in PMIC keypad (mtk-pmic-keys sends BUTTON_16 / ASSIST,
 * or scan 647). Loaded into system_server by PhoneWindowManager through LineageOS's
 * config_deviceKeyHandlerLibs/Classes (overlay LineageSdkHiBreak). Runs without the app's
 * resources. Never consumes gpio_keys (real Volume Up rocker).
 *
 * Supports 3-way gestures (Single press, Double press within 300ms, Long press 700ms) for both
 * Screen-on and Screen-off states.
 */
public class KeyHandler implements DeviceKeyHandler {
    private static final String TAG = "HiBreakKeyHandler";
    private static final int SCAN_SIDE_KEY = 115;
    private static final int SCAN_SIDE_KEY_ALT = 583;
    private static final int SCAN_SIDE_KEY_EXT = 647;
    private static final String KEYPAD_NAME = "mtk-pmic-keys";
    private static final int DEVICE_UNKNOWN = Integer.MIN_VALUE;
    private static final int MAX_TORCH_RETRIES = 6;
    private static final long DOUBLE_MS = 300;
    private static final long LONG_MS = 700;

    private static final String PRESS_SINGLE = "single";
    private static final String PRESS_DOUBLE = "double";
    private static final String PRESS_LONG = "long";

    private final Context mContext;
    private final Handler mHandler = BackgroundThread.getHandler();
    private final HardwareGesture mGesture = new HardwareGesture();
    private volatile int mKeypadDeviceId = DEVICE_UNKNOWN;
    private volatile boolean mTorchOn;
    private String mTorchCameraId;
    private boolean mTorchCallbackRegistered;
    private int mTorchRetries;
    private boolean mTorchRetryScheduled;
    private final Runnable mRetryInitTorch = () -> {
        mTorchRetryScheduled = false;
        initTorch();
    };

    public KeyHandler(Context context) {
        mContext = context;
        mHandler.post(() -> {
            resolveKeypad();
            initTorch();
        });
    }

    @Override
    public KeyEvent handleKeyEvent(KeyEvent event) {
        int scan = event.getScanCode();
        int code = event.getKeyCode();
        boolean isExtra = (scan == SCAN_SIDE_KEY && code == KeyEvent.KEYCODE_BUTTON_16)
                || (scan == SCAN_SIDE_KEY_ALT && code == KeyEvent.KEYCODE_ASSIST)
                || scan == SCAN_SIDE_KEY_EXT;
        if (!isExtra) {
            return event;
        }
        // Only accept side-key events (including scan 647) from mtk-pmic-keys;
        // gpio_keys emits scan 647 (KEY_SIDEVU_SONAR) alongside Volume Up/Down.
        int keypad = mKeypadDeviceId;
        if (keypad == DEVICE_UNKNOWN) {
            mHandler.post(this::resolveKeypad);
        } else if (event.getDeviceId() != keypad) {
            return event;
        }
        final KeyEvent copy = new KeyEvent(event);
        mHandler.post(() -> mGesture.onEvent(copy));
        return null;
    }

    private final class HardwareGesture {
        private boolean mDown;
        private boolean mInLong;
        private boolean mDoublePress;
        private boolean mPendingSingle;
        private long mLastUp;

        private final Runnable mLongAction = () -> {
            if (mDown && !mInLong && !mDoublePress) {
                mInLong = true;
                dispatch(PRESS_LONG);
            }
        };

        private final Runnable mSingleAction = () -> {
            if (mPendingSingle) {
                mPendingSingle = false;
                mLastUp = 0;
                dispatch(PRESS_SINGLE);
            }
        };

        void onEvent(KeyEvent event) {
            if (event.isCanceled() || (event.getFlags() & KeyEvent.FLAG_CANCELED) != 0) {
                cancel();
                return;
            }
            switch (event.getAction()) {
                case KeyEvent.ACTION_DOWN:
                    if (event.getRepeatCount() != 0 || mDown) return;
                    boolean second = mPendingSingle && mLastUp != 0
                            && event.getEventTime() - mLastUp >= 0
                            && event.getEventTime() - mLastUp <= DOUBLE_MS;
                    if (mPendingSingle) {
                        mPendingSingle = false;
                        mHandler.removeCallbacks(mSingleAction);
                        if (!second) dispatch(PRESS_SINGLE);
                    }
                    mDown = true;
                    mInLong = false;
                    mDoublePress = second;
                    if (second) {
                        dispatch(PRESS_DOUBLE);
                    } else {
                        mHandler.postDelayed(mLongAction, LONG_MS);
                    }
                    break;
                case KeyEvent.ACTION_UP:
                    if (!mDown) return;
                    mDown = false;
                    mHandler.removeCallbacks(mLongAction);
                    if (!mInLong && !mDoublePress) {
                        mPendingSingle = true;
                        mLastUp = event.getEventTime();
                        mHandler.postDelayed(mSingleAction, DOUBLE_MS);
                    } else {
                        mPendingSingle = false;
                        mLastUp = 0;
                    }
                    break;
                default:
                    break;
            }
        }

        void cancel() {
            mHandler.removeCallbacks(mLongAction);
            mHandler.removeCallbacks(mSingleAction);
            mDown = false;
            mInLong = false;
            mDoublePress = false;
            mPendingSingle = false;
            mLastUp = 0;
        }
    }

    private void resolveKeypad() {
        if (mKeypadDeviceId != DEVICE_UNKNOWN) return;
        try {
            InputManager im = mContext.getSystemService(InputManager.class);
            if (im == null) return;
            for (int id : im.getInputDeviceIds()) {
                InputDevice dev = im.getInputDevice(id);
                if (dev != null && KEYPAD_NAME.equals(dev.getName())) {
                    mKeypadDeviceId = id;
                    return;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "keypad lookup failed", e);
        }
    }

    private Context userContext(int userId) {
        if (userId == UserHandle.USER_SYSTEM) return mContext;
        try {
            return mContext.createContextAsUser(UserHandle.of(userId), 0);
        } catch (RuntimeException e) {
            return mContext;
        }
    }

    private static String settingKey(boolean screenOff, String press) {
        if (screenOff) {
            switch (press) {
                case PRESS_DOUBLE: return Keys.KEY_F1_OFF_DOUBLE;
                case PRESS_LONG: return Keys.KEY_F1_OFF_LONG;
                default: return Keys.KEY_F1_OFF_SINGLE;
            }
        }
        switch (press) {
            case PRESS_DOUBLE: return Keys.KEY_F1_DOUBLE;
            case PRESS_LONG: return Keys.KEY_F1_LONG;
            default: return Keys.KEY_F1_SINGLE;
        }
    }

    private static String defaultAction(boolean screenOff, String press) {
        if (screenOff) return Keys.DEFAULT_KEY_F1_OFF;
        if (PRESS_SINGLE.equals(press)) return Keys.DEFAULT_KEY_F1_SINGLE;
        if (PRESS_DOUBLE.equals(press)) return Keys.DEFAULT_KEY_F1_DOUBLE;
        return Keys.DEFAULT_KEY_F1_LONG;
    }

    private void dispatch(String press) {
        int userId = ActivityManager.getCurrentUser();
        ContentResolver cr = mContext.getContentResolver();
        PowerManager pm = mContext.getSystemService(PowerManager.class);
        boolean interactive = pm == null || pm.isInteractive();
        boolean screenOff = !interactive;

        String key = settingKey(screenOff, press);
        String action = Settings.System.getStringForUser(cr, key, userId);
        if (action == null && !screenOff && PRESS_SINGLE.equals(press)) {
            // Legacy fallback before Defaults v11 migration
            action = Settings.System.getStringForUser(cr, Keys.KEY_F1, userId);
        }
        if (action == null) {
            action = defaultAction(screenOff, press);
        }

        try {
            if (action.startsWith("app:")) {
                launchApp(action.substring(4), userId);
                return;
            }
            switch (action) {
                case "open_eink_panel":
                    wakeUp();
                    Settings.System.putStringForUser(cr, Keys.EINK_PANEL_TRIGGER,
                            Long.toString(SystemClock.elapsedRealtimeNanos()),
                            UserHandle.USER_SYSTEM);
                    break;
                case "eink_refresh":
                    if (interactive) {
                        Settings.System.putStringForUser(cr, Keys.EINK_REFRESH_REQUEST,
                                Long.toString(SystemClock.elapsedRealtimeNanos()),
                                UserHandle.USER_SYSTEM);
                    }
                    break;
                case "eink_mode":
                    if (interactive) {
                        int profile = Eink.clampProfile(Settings.System.getIntForUser(cr,
                                Keys.EINK_PROFILE, Eink.PROFILE_DEFAULT, UserHandle.USER_SYSTEM));
                        Settings.System.putIntForUser(cr, Keys.EINK_PROFILE,
                                profile == Eink.PROFILE_READING
                                        ? Eink.PROFILE_DEFAULT : Eink.PROFILE_READING,
                                UserHandle.USER_SYSTEM);
                    }
                    break;
                case "frontlight":
                    if (interactive) {
                        int on = Settings.System.getIntForUser(cr, Keys.FRONTLIGHT_ENABLED, 1,
                                UserHandle.USER_SYSTEM);
                        Settings.System.putIntForUser(cr, Keys.FRONTLIGHT_ENABLED,
                                on != 0 ? 0 : 1, UserHandle.USER_SYSTEM);
                    }
                    break;
                case "flashlight":
                    toggleTorch();
                    break;
                case "screenshot":
                    if (interactive) injectKey(KeyEvent.KEYCODE_SYSRQ);
                    break;
                case "camera":
                    wakeUp();
                    KeyguardManager km = mContext.getSystemService(KeyguardManager.class);
                    boolean locked = km != null && km.isKeyguardLocked();
                    startActivity(new Intent(locked
                            ? MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE
                            : MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), userId);
                    break;
                case "notifications":
                    wakeUp();
                    StatusBarManager sbm = mContext.getSystemService(StatusBarManager.class);
                    if (sbm != null) sbm.expandNotificationsPanel();
                    break;
                case "home":
                    if (interactive) injectKey(KeyEvent.KEYCODE_HOME);
                    break;
                case "back":
                    if (interactive) injectKey(KeyEvent.KEYCODE_BACK);
                    break;
                case "recents":
                    if (interactive) injectKey(KeyEvent.KEYCODE_APP_SWITCH);
                    break;
                case "volume_up":
                    if (interactive) injectKey(KeyEvent.KEYCODE_VOLUME_UP);
                    break;
                case "volume_down":
                    if (interactive) injectKey(KeyEvent.KEYCODE_VOLUME_DOWN);
                    break;
                default:
                    break;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "action " + action + " failed", e);
        }
    }

    private void launchApp(String pkg, int userId) {
        Intent intent = userContext(userId).getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) return;
        wakeUp();
        startActivity(intent, userId);
    }

    private void startActivity(Intent intent, int userId) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        mContext.startActivityAsUser(intent, UserHandle.of(userId));
    }

    private void wakeUp() {
        PowerManager pm = mContext.getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) {
            pm.wakeUp(SystemClock.uptimeMillis(), PowerManager.WAKE_REASON_GESTURE,
                    "hibreak:sidekey");
        }
    }

    private void injectKey(int keyCode) {
        InputManager im = mContext.getSystemService(InputManager.class);
        if (im == null) return;
        long now = SystemClock.uptimeMillis();
        for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            KeyEvent ev = new KeyEvent(now, now, action, keyCode, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
            im.injectInputEvent(ev, 0 /* INJECT_INPUT_EVENT_MODE_ASYNC */);
        }
    }

    private void initTorch() {
        if (mTorchCallbackRegistered) return;
        CameraManager cm = mContext.getSystemService(CameraManager.class);
        if (cm == null) return;
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                Boolean flash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && facing != null
                        && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    mTorchCameraId = id;
                    cm.registerTorchCallback(new CameraManager.TorchCallback() {
                        @Override
                        public void onTorchModeChanged(String cameraId, boolean enabled) {
                            if (cameraId.equals(mTorchCameraId)) mTorchOn = enabled;
                        }

                        @Override
                        public void onTorchModeUnavailable(String cameraId) {
                            if (cameraId.equals(mTorchCameraId)) mTorchOn = false;
                        }
                    }, mHandler);
                    mTorchCallbackRegistered = true;
                    mTorchRetryScheduled = false;
                    mHandler.removeCallbacks(mRetryInitTorch);
                    break;
                }
            }
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "torch init failed", e);
        }
        if (!mTorchCallbackRegistered && !mTorchRetryScheduled
                && mTorchRetries < MAX_TORCH_RETRIES) {
            mTorchRetryScheduled = true;
            mTorchRetries++;
            mHandler.postDelayed(mRetryInitTorch, 2000L * mTorchRetries);
        }
    }

    private void toggleTorch() {
        CameraManager cm = mContext.getSystemService(CameraManager.class);
        if (cm == null) return;
        try {
            if (!mTorchCallbackRegistered) initTorch();
            if (mTorchCameraId != null) {
                boolean next = !mTorchOn;
                cm.setTorchMode(mTorchCameraId, next);
                mTorchOn = next;
            }
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(TAG, "torch toggle failed", e);
        }
    }
}

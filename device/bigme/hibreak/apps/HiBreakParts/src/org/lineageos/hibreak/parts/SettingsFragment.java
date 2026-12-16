/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SeekBarPreference;
import androidx.preference.SwitchPreferenceCompat;

public class SettingsFragment extends PreferenceFragmentCompat {
    private static final long LIGHT_WRITE_INTERVAL_MS = 60;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private SystemSettingsStore mStore;
    private int mPendingCold = -1;
    private int mPendingWarm = -1;
    private long mLastLightWrite;
    private final Runnable mWriteLights = this::flushLights;
    private final ContentObserver mObserver = new ContentObserver(mHandler) {
        @Override
        public void onChange(boolean selfChange) {
            if (isAdded()) sync();
        }
    };

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        mStore = new SystemSettingsStore(requireContext().getContentResolver());
        getPreferenceManager().setPreferenceDataStore(mStore);
        setPreferencesFromResource(R.xml.settings, rootKey);

        Preference openCenter = findPreference("open_eink_center");
        if (openCenter != null) {
            openCenter.setOnPreferenceClickListener(p -> {
                FloatingEinkService.openPanel(requireContext());
                return true;
            });
        }

        SeekBarPreference cold = findPreference("frontlight_cold");
        if (cold != null) {
            cold.setOnPreferenceChangeListener((p, value) -> {
                scheduleLight(true, (Integer) value);
                return true;
            });
        }

        SeekBarPreference warm = findPreference("frontlight_warm");
        if (warm != null) {
            warm.setOnPreferenceChangeListener((p, value) -> {
                scheduleLight(false, (Integer) value);
                return true;
            });
        }

        Preference refresh = findPreference("eink_refresh_now");
        if (refresh != null) {
            refresh.setOnPreferenceClickListener(p -> {
                Eink.fullRefresh();
                return true;
            });
        }

        setupTextSwitches();
    }

    @Override
    public void onStart() {
        super.onStart();
        ContentResolver cr = requireContext().getContentResolver();
        for (String key : new String[] {
                Keys.BUBBLE_ENABLED,
                Keys.EINK_PROFILE,
                Keys.EINK_SPEED_MODE,
                Keys.FRONTLIGHT_ENABLED,
                Keys.FRONTLIGHT_COLD,
                Keys.FRONTLIGHT_WARM,
                Keys.KEY_F1_SINGLE,
                Keys.KEY_F1_DOUBLE,
                Keys.KEY_F1_LONG,
                Keys.SLEEP_PHOTO_ENABLED,
                Keys.SLEEP_PHOTO_LIST
        }) {
            cr.registerContentObserver(Settings.System.getUriFor(key), false, mObserver);
        }
        sync();
    }

    @Override
    public void onResume() {
        super.onResume();
        requireActivity().setTitle(R.string.settings_title);
        sync();
    }

    @Override
    public void onPause() {
        flushLightsNow();
        super.onPause();
    }

    @Override
    public void onStop() {
        flushLightsNow();
        requireContext().getContentResolver().unregisterContentObserver(mObserver);
        super.onStop();
    }

    private void scheduleLight(boolean isCold, int value) {
        int clamped = Math.max(0, Math.min(100, value));
        if (isCold) mPendingCold = clamped;
        else mPendingWarm = clamped;
        if (clamped > 0 && !mStore.getBoolean("frontlight_enabled", true)) {
            mStore.putBoolean("frontlight_enabled", true);
        }
        long wait = mLastLightWrite + LIGHT_WRITE_INTERVAL_MS - SystemClock.uptimeMillis();
        mHandler.removeCallbacks(mWriteLights);
        if (wait <= 0) {
            flushLights();
        } else {
            mHandler.postDelayed(mWriteLights, wait);
        }
    }

    private void flushLightsNow() {
        mHandler.removeCallbacks(mWriteLights);
        flushLights();
    }

    private void flushLights() {
        if (!isAdded()) return;
        boolean wrote = false;
        if (mPendingCold >= 0) {
            mStore.putInt("frontlight_cold", mPendingCold);
            mPendingCold = -1;
            wrote = true;
        }
        if (mPendingWarm >= 0) {
            mStore.putInt("frontlight_warm", mPendingWarm);
            mPendingWarm = -1;
            wrote = true;
        }
        if (wrote) mLastLightWrite = SystemClock.uptimeMillis();
    }

    private void sync() {
        SwitchPreferenceCompat bubble = findPreference("bubble_enabled");
        if (bubble != null) bubble.setChecked(mStore.getBoolean("bubble_enabled", false));

        ListPreference profile = findPreference("eink_profile");
        if (profile != null) {
            profile.setValue(mStore.getString("eink_profile", profile.getValue()));
        }

        ListPreference speed = findPreference("eink_speed_mode");
        if (speed != null) {
            speed.setValue(mStore.getString("eink_speed_mode", Eink.SPEED_AUTO));
        }

        SwitchPreferenceCompat fl = findPreference("frontlight_enabled");
        if (fl != null) fl.setChecked(mStore.getBoolean("frontlight_enabled", true));

        SeekBarPreference cold = findPreference("frontlight_cold");
        if (cold != null && mPendingCold < 0) {
            cold.setValue(mStore.getInt("frontlight_cold", Keys.DEFAULT_COLD));
        }

        SeekBarPreference warm = findPreference("frontlight_warm");
        if (warm != null && mPendingWarm < 0) {
            warm.setValue(mStore.getInt("frontlight_warm", Keys.DEFAULT_WARM));
        }

        Preference buttons = findPreference("button_settings");
        if (buttons != null) {
            CharSequence s = describeAction(mStore.getString("key_f1_single", Keys.DEFAULT_KEY_F1_SINGLE));
            CharSequence d = describeAction(mStore.getString("key_f1_double", Keys.DEFAULT_KEY_F1_DOUBLE));
            CharSequence l = describeAction(mStore.getString("key_f1_long", Keys.DEFAULT_KEY_F1_LONG));
            buttons.setSummary(getString(R.string.button_settings_summary_fmt, s, d, l));
        }

        ContentResolver cr = requireContext().getContentResolver();
        SwitchPreferenceCompat bold = findPreference("text_bold");
        if (bold != null) {
            bold.setChecked(Settings.Secure.getInt(cr,
                    Settings.Secure.FONT_WEIGHT_ADJUSTMENT, 0) > 0);
        }
        SwitchPreferenceCompat anim = findPreference("no_animations");
        if (anim != null) {
            anim.setChecked(Settings.Global.getFloat(cr,
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f);
        }
    }

    private void setupTextSwitches() {
        ContentResolver cr = requireContext().getContentResolver();
        SwitchPreferenceCompat bold = findPreference("text_bold");
        if (bold != null) {
            bold.setChecked(Settings.Secure.getInt(cr,
                    Settings.Secure.FONT_WEIGHT_ADJUSTMENT, 0) > 0);
            bold.setOnPreferenceChangeListener((p, v) -> Settings.Secure.putInt(cr,
                    Settings.Secure.FONT_WEIGHT_ADJUSTMENT,
                    (Boolean) v ? Defaults.BOLD_WEIGHT_ADJUSTMENT : 0));
        }
        SwitchPreferenceCompat anim = findPreference("no_animations");
        if (anim != null) {
            anim.setChecked(Settings.Global.getFloat(cr,
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f);
            anim.setOnPreferenceChangeListener((p, v) -> {
                float scale = (Boolean) v ? 0f : 1f;
                return Settings.Global.putFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
                        && Settings.Global.putFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE,
                                scale)
                        && Settings.Global.putFloat(cr,
                                Settings.Global.TRANSITION_ANIMATION_SCALE, scale);
            });
        }
    }

    private CharSequence describeAction(String value) {
        if (value == null) return "";
        if (value.startsWith("app:")) {
            return AppList.label(requireContext(), value.substring(4));
        }
        String[] values = getResources().getStringArray(R.array.key_action_values);
        String[] entries = getResources().getStringArray(R.array.key_action_entries);
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) return entries[i];
        }
        return value;
    }
}

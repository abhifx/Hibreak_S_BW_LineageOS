/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

/**
 * 3-way hardware side button configuration (Single, Double 300ms, Long 700ms)
 * separately for Screen-on and Screen-off states.
 */
public class ButtonSettingsFragment extends PreferenceFragmentCompat {
    private static final String[] KEY_PREFS = {
            "key_f1_single",
            "key_f1_double",
            "key_f1_long",
            "key_f1_off_single",
            "key_f1_off_double",
            "key_f1_off_long",
    };

    private static final String[] DEFAULT_VALUES = {
            Keys.DEFAULT_KEY_F1_SINGLE,
            Keys.DEFAULT_KEY_F1_DOUBLE,
            Keys.DEFAULT_KEY_F1_LONG,
            Keys.DEFAULT_KEY_F1_OFF,
            Keys.DEFAULT_KEY_F1_OFF,
            Keys.DEFAULT_KEY_F1_OFF,
    };

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private SystemSettingsStore mStore;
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
        setPreferencesFromResource(R.xml.button_settings, rootKey);

        for (int i = 0; i < KEY_PREFS.length; i++) {
            final String key = KEY_PREFS[i];
            final String def = DEFAULT_VALUES[i];
            ListPreference pref = findPreference(key);
            if (pref == null) continue;
            pref.setSummaryProvider(p -> describeAction(mStore.getString(key, def)));
            pref.setOnPreferenceChangeListener((p, value) -> {
                if ("app".equals(value)) {
                    Bundle args = new Bundle();
                    args.putString(AppPickerFragment.ARG_KEY, key);
                    AppPickerFragment picker = new AppPickerFragment();
                    picker.setArguments(args);
                    ((SettingsActivity) requireActivity()).open(picker,
                            getString(R.string.key_pick_app));
                    return false;
                }
                return true;
            });
        }

        Preference reset = findPreference("key_reset_defaults");
        if (reset != null) {
            reset.setOnPreferenceClickListener(p -> {
                for (int i = 0; i < KEY_PREFS.length; i++) {
                    mStore.putString(KEY_PREFS[i], DEFAULT_VALUES[i]);
                }
                sync();
                Toast.makeText(requireContext(), R.string.button_reset_done,
                        Toast.LENGTH_SHORT).show();
                return true;
            });
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        ContentResolver cr = requireContext().getContentResolver();
        for (String key : KEY_PREFS) {
            cr.registerContentObserver(Settings.System.getUriFor(Keys.PREFIX + key),
                    false, mObserver);
        }
        sync();
    }

    @Override
    public void onResume() {
        super.onResume();
        requireActivity().setTitle(R.string.button_settings_title);
        sync();
    }

    @Override
    public void onStop() {
        requireContext().getContentResolver().unregisterContentObserver(mObserver);
        super.onStop();
    }

    private void sync() {
        for (int i = 0; i < KEY_PREFS.length; i++) {
            ListPreference pref = findPreference(KEY_PREFS[i]);
            if (pref == null) continue;
            pref.setValue(mStore.getString(KEY_PREFS[i], DEFAULT_VALUES[i]));
        }
    }

    private CharSequence describeAction(String value) {
        if (value == null) return null;
        if (value.startsWith("app:")) {
            return getString(R.string.action_app_named,
                    AppList.label(requireContext(), value.substring(4)));
        }
        String[] values = getResources().getStringArray(R.array.key_action_values);
        String[] entries = getResources().getStringArray(R.array.key_action_entries);
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) return entries[i];
        }
        return value;
    }
}

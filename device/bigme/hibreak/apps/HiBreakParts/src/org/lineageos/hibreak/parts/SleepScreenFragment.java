/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Settings > Display > E-ink & front light > Sleep screen:
 * custom grayscale sleep photo frame, weather, and next calendar event.
 */
public class SleepScreenFragment extends PreferenceFragmentCompat {
    private static final String TAG = "HiBreakSleepSettings";
    private static final int REQ_PICK_PHOTOS = 1001;
    /** Set by the floating panel's "Add images" action to open the picker right away. */
    static final String EXTRA_PICK_PHOTOS = "pick_sleep_photos";

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private SystemSettingsStore mStore;
    private SwitchPreferenceCompat mPhotoToggle;
    private Preference mPhotoPick;
    private Preference mPhotoClear;
    private Preference mCity;
    private AlertDialog mDialog;
    private boolean mSearching;
    private boolean mImporting;
    private final AtomicInteger mSearchSeq = new AtomicInteger();

    private final ContentObserver mPhotoObserver = new ContentObserver(mHandler) {
        @Override
        public void onChange(boolean selfChange) {
            if (isAdded()) updatePhotoSummary();
        }
    };

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        ContentResolver cr = requireContext().getContentResolver();
        mStore = new SystemSettingsStore(cr);
        getPreferenceManager().setPreferenceDataStore(mStore);
        setPreferencesFromResource(R.xml.sleep_screen, rootKey);

        mPhotoToggle = findPreference("sleep_photo");
        if (mPhotoToggle != null) {
            mPhotoToggle.setOnPreferenceChangeListener((p, val) -> {
                boolean enabled = (Boolean) val;
                if (enabled && SleepPhotoManager.count(requireContext()) == 0) {
                    Toast.makeText(requireContext(), R.string.sleep_photo_pick_first,
                            Toast.LENGTH_SHORT).show();
                    launchPhotoPicker();
                    return false;
                }
                SleepPhotoManager.bumpVersion(cr);
                return true;
            });
        }

        mPhotoPick = findPreference("sleep_photo_pick");
        if (mPhotoPick != null) {
            mPhotoPick.setOnPreferenceClickListener(p -> {
                launchPhotoPicker();
                return true;
            });
        }

        mPhotoClear = findPreference("sleep_photo_clear");
        if (mPhotoClear != null) {
            mPhotoClear.setOnPreferenceClickListener(p -> {
                confirmClearPhotos();
                return true;
            });
        }

        ListPreference unit = findPreference("sleep_weather_unit");
        if (unit != null) {
            unit.setPersistent(false);
            unit.setValue(Weather.unit(cr));
            unit.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
            unit.setOnPreferenceChangeListener((p, value) -> {
                mStore.putString("sleep_weather_unit", (String) value);
                return true;
            });
        }

        mCity = findPreference("sleep_weather_city");
        if (mCity != null) {
            updateCitySummary();
            mCity.setOnPreferenceClickListener(p -> {
                askForCity();
                return true;
            });
        }

        updatePhotoSummary();
    }

    @Override
    public void onStart() {
        super.onStart();
        ContentResolver cr = requireContext().getContentResolver();
        cr.registerContentObserver(Settings.System.getUriFor(Keys.SLEEP_PHOTO_LIST),
                false, mPhotoObserver);
        cr.registerContentObserver(Settings.System.getUriFor(Keys.SLEEP_PHOTO_ENABLED),
                false, mPhotoObserver);
        updatePhotoSummary();
    }

    @Override
    public void onResume() {
        super.onResume();
        requireActivity().setTitle(R.string.sleep_title);
        if (mCity != null && !mSearching) updateCitySummary();
        updatePhotoSummary();
        // Opened from the floating panel's "Add images": launch the picker once and clear
        // the trigger from the activity intent so returning from the picker does not repeat it.
        if (requireActivity().getIntent() != null
                && requireActivity().getIntent().getBooleanExtra(EXTRA_PICK_PHOTOS, false)) {
            requireActivity().getIntent().removeExtra(EXTRA_PICK_PHOTOS);
            launchPhotoPicker();
        }
    }

    @Override
    public void onStop() {
        requireContext().getContentResolver().unregisterContentObserver(mPhotoObserver);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        mSearchSeq.incrementAndGet();
        mSearching = false;
        if (mDialog != null) {
            mDialog.dismiss();
            mDialog = null;
        }
        super.onDestroyView();
    }

    @SuppressWarnings("deprecation")
    private void launchPhotoPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_PHOTOS);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_PHOTOS || resultCode != Activity.RESULT_OK || data == null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;

        Context app = requireContext().getApplicationContext();
        mImporting = true;
        if (mPhotoPick != null) mPhotoPick.setSummary(R.string.sleep_photo_importing);
        new Thread(() -> {
            int count = SleepPhotoManager.importPhotos(app, uris);
            Activity activity = getActivity();
            if (activity == null) return;
            activity.runOnUiThread(() -> {
                mImporting = false;
                if (!isAdded() || activity.isFinishing() || activity.isDestroyed()) return;
                updatePhotoSummary();
                if (count > 0) {
                    Toast.makeText(app,
                            getResources().getQuantityString(
                                    R.plurals.sleep_photo_imported, count, count),
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(app, R.string.sleep_photo_import_error,
                            Toast.LENGTH_SHORT).show();
                }
            });
        }, "HiBreakImportSleepPhoto").start();
    }

    private void confirmClearPhotos() {
        Context context = requireContext();
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.sleep_photo_clear)
                .setMessage(R.string.sleep_photo_clear_confirm)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    SleepPhotoManager.clearPhotos(context);
                    updatePhotoSummary();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        if (mDialog != null) mDialog.dismiss();
        mDialog = dialog;
        dialog.show();
    }

    private void updatePhotoSummary() {
        if (!isAdded() || mImporting) return;
        SleepPhotoManager.syncSleepStyle(requireContext());
        int n = SleepPhotoManager.count(requireContext());
        if (mPhotoPick != null) {
            mPhotoPick.setSummary(n == 0
                    ? getString(R.string.sleep_photo_count_zero)
                    : getResources().getQuantityString(R.plurals.sleep_photo_count, n, n));
        }
        if (mPhotoToggle != null) {
            boolean enabled = Settings.System.getInt(requireContext().getContentResolver(),
                    Keys.SLEEP_PHOTO_ENABLED, 0) != 0;
            mPhotoToggle.setChecked(enabled && n > 0);
        }
        if (mPhotoClear != null) {
            mPhotoClear.setEnabled(n > 0);
        }
    }

    private void updateCitySummary() {
        Weather.City city = Weather.City.decode(Settings.System.getString(
                requireContext().getContentResolver(), Keys.SLEEP_WEATHER_CITY));
        mCity.setSummary(city != null ? city.name : getString(R.string.sleep_weather_city_none));
    }

    private void askForCity() {
        Context context = requireContext();
        EditText input = new EditText(context);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setHint(R.string.sleep_weather_city_hint);
        Weather.City current = Weather.City.decode(
                Settings.System.getString(context.getContentResolver(), Keys.SLEEP_WEATHER_CITY));
        if (current != null) {
            input.setText(current.name);
            input.selectAll();
        }
        FrameLayout frame = new FrameLayout(context);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        frame.setPadding(pad, pad / 2, pad, 0);
        frame.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.sleep_weather_city)
                .setView(frame)
                .setPositiveButton(R.string.sleep_weather_search,
                        (d, which) -> search(input.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            dialog.dismiss();
            search(input.getText().toString().trim());
            return true;
        });
        dialog.setOnDismissListener(d -> {
            if (mDialog == dialog) mDialog = null;
        });
        if (mDialog != null) mDialog.dismiss();
        mDialog = dialog;
        dialog.show();
        input.requestFocus();
    }

    private void search(String query) {
        if (query.isEmpty()) return;
        final int seq = mSearchSeq.incrementAndGet();
        final Context app = requireContext().getApplicationContext();
        mSearching = true;
        mCity.setSummary(R.string.sleep_weather_searching);
        new Thread(() -> {
            List<Weather.City> found = null;
            try {
                found = Weather.search(query);
            } catch (Exception e) {
                Log.w(TAG, "city search failed: " + e);
            }
            final List<Weather.City> result = found;
            Activity activity = getActivity();
            if (activity == null) return;
            activity.runOnUiThread(() -> {
                if (seq != mSearchSeq.get() || activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                mSearching = false;
                if (!isAdded()) return;
                if (mCity != null) updateCitySummary();
                if (!isResumed()) return;
                if (result == null) {
                    Toast.makeText(app, R.string.sleep_weather_error, Toast.LENGTH_LONG).show();
                } else if (result.isEmpty()) {
                    Toast.makeText(app, getString(R.string.sleep_weather_no_match, query),
                            Toast.LENGTH_LONG).show();
                } else {
                    choose(result);
                }
            });
        }, "HiBreakCitySearch").start();
    }

    private void choose(List<Weather.City> cities) {
        CharSequence[] labels = new CharSequence[cities.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = cities.get(i).label();
        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.sleep_weather_city)
                .setItems(labels, (d, which) -> {
                    Settings.System.putString(requireContext().getContentResolver(),
                            Keys.SLEEP_WEATHER_CITY, cities.get(which).encode());
                    updateCitySummary();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnDismissListener(d -> {
            if (mDialog == dialog) mDialog = null;
        });
        if (mDialog != null) mDialog.dismiss();
        mDialog = dialog;
        dialog.show();
    }
}

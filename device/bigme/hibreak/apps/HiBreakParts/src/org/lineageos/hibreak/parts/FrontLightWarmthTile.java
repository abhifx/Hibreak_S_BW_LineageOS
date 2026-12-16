/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.AlertDialog;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Quick Settings tile opening a dual Cold & Warm light dialog. Long-press opens settings. */
public class FrontLightWarmthTile extends TileService {
    private static final long WRITE_INTERVAL_MS = 60;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private boolean mDragging;
    private boolean mListening;
    private AlertDialog mDialog;
    private int mPendingCold = -1;
    private int mPendingWarm = -1;
    private long mLastWrite;
    private final Runnable mWritePending = this::writePending;
    private final ContentObserver mObserver = new ContentObserver(mHandler) {
        @Override
        public void onChange(boolean selfChange) {
            if (!mDragging) refresh();
        }
    };

    @Override
    public void onStartListening() {
        if (!mListening) {
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Keys.FRONTLIGHT_COLD), false, mObserver);
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Keys.FRONTLIGHT_WARM), false, mObserver);
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Keys.FRONTLIGHT_ENABLED), false, mObserver);
            mListening = true;
        }
        refresh();
    }

    @Override
    public void onStopListening() {
        unregisterObserver();
    }

    private void unregisterObserver() {
        if (mListening) {
            getContentResolver().unregisterContentObserver(mObserver);
            mListening = false;
        }
    }

    @Override
    public void onClick() {
        int coldNow = FrontLightController.getCold(this);
        int warmNow = FrontLightController.getWarm(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        TextView coldLabel = new TextView(this);
        coldLabel.setText(getString(R.string.frontlight_cold_pct, coldNow));
        box.addView(coldLabel);
        SeekBar coldBar = makeBar(coldNow, true, coldLabel, R.string.frontlight_cold_pct);
        box.addView(coldBar);

        TextView warmLabel = new TextView(this);
        warmLabel.setText(getString(R.string.frontlight_warm_pct, warmNow));
        warmLabel.setPadding(0, pad / 2, 0, 0);
        box.addView(warmLabel);
        SeekBar warmBar = makeBar(warmNow, false, warmLabel, R.string.frontlight_warm_pct);
        box.addView(warmBar);

        AlertDialog dialog = new AlertDialog.Builder(this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.cat_frontlight)
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnDismissListener(d -> {
            mHandler.removeCallbacks(mWritePending);
            writePending();
            mDragging = false;
            if (mDialog == dialog) mDialog = null;
            refresh();
        });
        if (mDialog != null) mDialog.dismiss();
        mDialog = dialog;
        showDialog(dialog);
    }

    private SeekBar makeBar(int initial, boolean isCold, TextView label, int fmtRes) {
        int pad = Math.round(10 * getResources().getDisplayMetrics().density);
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(initial);
        bar.setPadding(0, pad, 0, pad);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                label.setText(getString(fmtRes, progress));
                if (isCold) mPendingCold = progress;
                else mPendingWarm = progress;
                long wait = mLastWrite + WRITE_INTERVAL_MS - SystemClock.uptimeMillis();
                mHandler.removeCallbacks(mWritePending);
                if (wait <= 0) writePending();
                else mHandler.postDelayed(mWritePending, wait);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                mDragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                mHandler.removeCallbacks(mWritePending);
                writePending();
                mDragging = false;
                refresh();
            }
        });
        return bar;
    }

    private void writePending() {
        boolean wrote = false;
        if (mPendingCold >= 0) {
            Settings.System.putInt(getContentResolver(), Keys.FRONTLIGHT_COLD, mPendingCold);
            mPendingCold = -1;
            wrote = true;
        }
        if (mPendingWarm >= 0) {
            Settings.System.putInt(getContentResolver(), Keys.FRONTLIGHT_WARM, mPendingWarm);
            mPendingWarm = -1;
            wrote = true;
        }
        if (wrote) mLastWrite = SystemClock.uptimeMillis();
    }

    @Override
    public void onDestroy() {
        unregisterObserver();
        if (mDialog != null) {
            mDialog.dismiss();
            mDialog = null;
        }
        mHandler.removeCallbacks(mWritePending);
        writePending();
        mDragging = false;
        super.onDestroy();
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean enabled = Settings.System.getInt(getContentResolver(),
                Keys.FRONTLIGHT_ENABLED, 1) != 0;
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setSubtitle(getString(R.string.frontlight_dual_subtitle,
                FrontLightController.getCold(this), FrontLightController.getWarm(this)));
        tile.updateTile();
    }
}

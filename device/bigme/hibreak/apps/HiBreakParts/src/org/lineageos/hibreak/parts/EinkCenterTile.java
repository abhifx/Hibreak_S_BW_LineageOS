/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.StatusBarManager;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Opens the Floating E-ink Center overlay above any app. Long-press opens HiBreak settings. */
public class EinkCenterTile extends TileService {
    private static final long PANEL_CLOSE_DELAY_MS = 350;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private boolean mListening;
    private final Runnable mOpenPanel = () -> FloatingEinkService.openPanel(this);
    private final ContentObserver mObserver = new ContentObserver(mHandler) {
        @Override
        public void onChange(boolean selfChange) {
            refresh();
        }
    };

    @Override
    public void onStartListening() {
        if (!mListening) {
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Keys.EINK_PROFILE), false, mObserver);
            mListening = true;
        }
        refresh();
    }

    @Override
    public void onStopListening() {
        unregisterObserver();
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacks(mOpenPanel);
        unregisterObserver();
        super.onDestroy();
    }

    private void unregisterObserver() {
        if (mListening) {
            getContentResolver().unregisterContentObserver(mObserver);
            mListening = false;
        }
    }

    @Override
    public void onClick() {
        StatusBarManager sbm = getSystemService(StatusBarManager.class);
        if (sbm != null) sbm.collapsePanels();
        mHandler.removeCallbacks(mOpenPanel);
        mHandler.postDelayed(mOpenPanel, PANEL_CLOSE_DELAY_MS);
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean reading = Eink.getProfile(getContentResolver()) == Eink.PROFILE_READING;
        tile.setState(Tile.STATE_ACTIVE);
        tile.setSubtitle(getString(reading
                ? R.string.profile_reading_short : R.string.profile_default_short));
        tile.updateTile();
    }
}

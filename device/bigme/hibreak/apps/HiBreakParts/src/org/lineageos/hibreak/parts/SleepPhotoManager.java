/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemProperties;
import android.os.UserManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Manages custom sleep-screen photos in Device-Protected Storage so SystemUI can display them
 * cleanly even before the first unlock, and optionally cycles them on each sleep + syncs the
 * lock screen wallpaper.
 */
final class SleepPhotoManager {
    private static final String TAG = "HiBreakSleepPhoto";
    private static final String DIR_NAME = "sleep_photos";
    // Stored at the panel's own size: the sleep screen and the lock wallpaper both draw
    // them full-screen, and anything smaller is visibly soft on e-ink.
    private static final int PHOTO_W = 720;
    private static final int PHOTO_H = 1440;
    private static final int SCREEN_W = 720;
    private static final int SCREEN_H = 1440;

    private final Context mContext;
    private final Handler mHandler;

    SleepPhotoManager(Context context) {
        mContext = context.getApplicationContext();
        HandlerThread thread = new HandlerThread("HiBreakSleepPhoto");
        thread.start();
        mHandler = new Handler(thread.getLooper());
    }

    /** Tells SurfaceFlinger (EinkMotion) whether the sleep screen is showing a photo. */
    static void syncSleepStyle(Context context) {
        ContentResolver cr = context.getContentResolver();
        boolean photo = Settings.System.getInt(cr, Keys.SLEEP_PHOTO_ENABLED, 0) != 0
                && !photoList(context).isEmpty();
        try {
            SystemProperties.set("persist.vendor.xrz.hibreak_sleep_style",
                    photo ? "polaroid" : "clock");
        } catch (RuntimeException e) {
            Log.w(TAG, "sleep style property", e);
        }
    }

    void start() {
        syncSleepStyle(mContext);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_UNLOCKED);
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    onScreenOff();
                } else if (Intent.ACTION_USER_UNLOCKED.equals(action)) {
                    syncLockWallpaperAsync();
                }
            }
        }, filter, null, mHandler, Context.RECEIVER_NOT_EXPORTED);
    }

    private void onScreenOff() {
        ContentResolver cr = mContext.getContentResolver();
        syncSleepStyle(mContext);
        if (Settings.System.getInt(cr, Keys.SLEEP_PHOTO_ENABLED, 0) == 0) return;
        List<String> list = photoList(mContext);
        if (list.isEmpty()) return;
        final long now = System.currentTimeMillis();
        final int interval = intSetting(cr, Keys.SLEEP_PHOTO_INTERVAL, 0);
        final long last = Settings.System.getLong(cr, Keys.SLEEP_PHOTO_LAST, 0L);
        // 0 = a new picture on every sleep; otherwise only once the interval elapsed.
        final boolean due = interval <= 0 || last == 0 || now - last >= interval * 60000L;
        if (Settings.System.getInt(cr, Keys.SLEEP_PHOTO_CYCLE, 1) != 0 && list.size() > 1 && due
                && !quietNow(cr, now)) {
            int cur = Settings.System.getInt(cr, Keys.SLEEP_PHOTO_INDEX, 0);
            int next = (cur + 1) % list.size();
            Settings.System.putInt(cr, Keys.SLEEP_PHOTO_INDEX, next);
            Settings.System.putLong(cr, Keys.SLEEP_PHOTO_LAST, now);
            bumpVersion(cr);
            syncLockWallpaperIfAllowed();
        }
    }

    private static int intSetting(ContentResolver cr, String key, int def) {
        String s = Settings.System.getString(cr, key);
        if (TextUtils.isEmpty(s)) return def;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** True inside the quiet-hours window (start == end means all day). */
    private static boolean quietNow(ContentResolver cr, long now) {
        int start = intSetting(cr, Keys.SLEEP_QUIET_START, -1);
        int end = intSetting(cr, Keys.SLEEP_QUIET_END, -1);
        if (start < 0 || end < 0) return false;
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(now);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY);
        return start <= end ? (h >= start && h < end) : (h >= start || h < end);
    }

    private void syncLockWallpaperAsync() {
        mHandler.post(this::syncLockWallpaperIfAllowed);
    }

    private void syncLockWallpaperIfAllowed() {
        ContentResolver cr = mContext.getContentResolver();
        if (Settings.System.getInt(cr, Keys.SLEEP_PHOTO_ENABLED, 0) == 0) return;
        if (Settings.System.getInt(cr, Keys.SLEEP_PHOTO_LOCK_WALL, 1) == 0) return;
        UserManager um = mContext.getSystemService(UserManager.class);
        if (um == null || !um.isUserUnlocked()) return;
        File current = currentFile(mContext);
        if (current == null || !current.isFile()) return;
        Bitmap photo = BitmapFactory.decodeFile(current.getAbsolutePath());
        if (photo == null) return;
        Bitmap lock = Bitmap.createBitmap(SCREEN_W, SCREEN_H, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(lock);
            c.drawColor(Color.WHITE);
            // Full-bleed, centre-cropped like the sleep screen: the old framed box
            // shrank the photo and left a wide white margin, which read as low quality.
            float scale = Math.max(SCREEN_W / (float) photo.getWidth(),
                                   SCREEN_H / (float) photo.getHeight());
            float dw = photo.getWidth() * scale;
            float dh = photo.getHeight() * scale;
            RectF dst = new RectF((SCREEN_W - dw) / 2f, (SCREEN_H - dh) / 2f,
                                  (SCREEN_W + dw) / 2f, (SCREEN_H + dh) / 2f);
            c.drawBitmap(photo, null, dst, new Paint(Paint.FILTER_BITMAP_FLAG));
            WallpaperManager.getInstance(mContext).setBitmap(
                    lock, null, true, WallpaperManager.FLAG_LOCK);
        } catch (Throwable e) {
            Log.w(TAG, "sync lock wallpaper failed", e);
        } finally {
            photo.recycle();
            lock.recycle();
        }
    }

    static File photoDir(Context context) {
        Context de = context.createDeviceProtectedStorageContext();
        File dir = new File(de.getFilesDir(), DIR_NAME);
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    static List<String> photoList(Context context) {
        String raw = Settings.System.getString(context.getContentResolver(), Keys.SLEEP_PHOTO_LIST);
        List<String> out = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) return out;
        File dir = photoDir(context);
        for (String name : raw.split(";")) {
            String trimmed = name.trim();
            if (trimmed.isEmpty() || trimmed.contains("/") || trimmed.contains("..")) continue;
            if (new File(dir, trimmed).isFile()) out.add(trimmed);
        }
        return out;
    }

    static int count(Context context) {
        return photoList(context).size();
    }

    static File currentFile(Context context) {
        List<String> list = photoList(context);
        if (list.isEmpty()) return null;
        int idx = Settings.System.getInt(context.getContentResolver(), Keys.SLEEP_PHOTO_INDEX, 0);
        if (idx < 0 || idx >= list.size()) idx = 0;
        return new File(photoDir(context), list.get(idx));
    }

    static int importPhotos(Context context, List<Uri> uris) {
        if (uris == null || uris.isEmpty()) return 0;
        File dir = photoDir(context);
        List<String> list = new ArrayList<>(photoList(context));
        int imported = 0;
        long stamp = System.currentTimeMillis();
        for (int i = 0; i < uris.size(); i++) {
            Uri uri = uris.get(i);
            Bitmap rendered = decodeAndProcess(context, uri);
            if (rendered == null) continue;
            String name = "photo_" + stamp + "_" + i + ".png";
            File dst = new File(dir, name);
            try (FileOutputStream out = new FileOutputStream(dst)) {
                if (rendered.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    list.add(name);
                    imported++;
                }
            } catch (IOException e) {
                Log.w(TAG, "failed saving " + dst, e);
            } finally {
                rendered.recycle();
            }
        }
        if (imported > 0) {
            ContentResolver cr = context.getContentResolver();
            Settings.System.putString(cr, Keys.SLEEP_PHOTO_LIST, TextUtils.join(";", list));
            Settings.System.putInt(cr, Keys.SLEEP_PHOTO_ENABLED, 1);
            // Point to the first newly imported photo right away so user sees it immediately.
            int firstNewIdx = list.size() - imported;
            Settings.System.putInt(cr, Keys.SLEEP_PHOTO_INDEX, Math.max(0, firstNewIdx));
            bumpVersion(cr);
            syncSleepStyle(context);
            new SleepPhotoManager(context).syncLockWallpaperIfAllowed();
        }
        return imported;
    }

    static void clearPhotos(Context context) {
        File dir = photoDir(context);
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) f.delete();
        }
        ContentResolver cr = context.getContentResolver();
        Settings.System.putString(cr, Keys.SLEEP_PHOTO_LIST, "");
        Settings.System.putInt(cr, Keys.SLEEP_PHOTO_INDEX, 0);
        Settings.System.putInt(cr, Keys.SLEEP_PHOTO_ENABLED, 0);
        bumpVersion(cr);
        syncSleepStyle(context);
    }

    static void bumpVersion(ContentResolver cr) {
        int ver = Settings.System.getInt(cr, Keys.SLEEP_PHOTO_VER, 0);
        Settings.System.putInt(cr, Keys.SLEEP_PHOTO_VER, ver + 1);
    }

    private static Bitmap decodeAndProcess(Context context, Uri uri) {
        ContentResolver cr = context.getContentResolver();
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream is = cr.openInputStream(uri)) {
            if (is != null) {
                ExifInterface exif = new ExifInterface(is);
                orientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (IOException ignored) {
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) return null;
            BitmapFactory.decodeStream(is, null, bounds);
        } catch (IOException e) {
            return null;
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= PHOTO_W
                && bounds.outHeight / (sample * 2) >= PHOTO_H) {
            sample *= 2;
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) return null;
            decoded = BitmapFactory.decodeStream(is, null, opts);
        } catch (IOException e) {
            return null;
        }
        if (decoded == null) return null;

        Bitmap oriented = applyExif(decoded, orientation);
        try {
            Bitmap out = Bitmap.createBitmap(PHOTO_W, PHOTO_H, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            canvas.drawColor(Color.WHITE);
            float scale = Math.max(PHOTO_W / (float) oriented.getWidth(),
                    PHOTO_H / (float) oriented.getHeight());
            float dw = oriented.getWidth() * scale;
            float dh = oriented.getHeight() * scale;
            RectF dst = new RectF(
                    (PHOTO_W - dw) / 2f, (PHOTO_H - dh) / 2f,
                    (PHOTO_W + dw) / 2f, (PHOTO_H + dh) / 2f);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(0f);
            cm.postConcat(new ColorMatrix(new float[] {
                    1.12f, 0f, 0f, 0f, -12f,
                    0f, 1.12f, 0f, 0f, -12f,
                    0f, 0f, 1.12f, 0f, -12f,
                    0f, 0f, 0f, 1f, 0f
            }));
            paint.setColorFilter(new ColorMatrixColorFilter(cm));
            canvas.drawBitmap(oriented, null, dst, paint);
            return out;
        } finally {
            oriented.recycle();
        }
    }

    private static Bitmap applyExif(Bitmap src, int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                m.postRotate(90f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                m.postRotate(180f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                m.postRotate(270f);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                m.preScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                m.preScale(1f, -1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                m.postRotate(90f);
                m.preScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                m.postRotate(270f);
                m.preScale(-1f, 1f);
                break;
            default:
                return src;
        }
        Bitmap rotated = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
        if (rotated != src) src.recycle();
        return rotated;
    }
}

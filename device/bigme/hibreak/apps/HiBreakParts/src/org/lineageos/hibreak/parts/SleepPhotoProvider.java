/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * DirectBoot-aware read-only provider exposing the active sleep screen photo to SystemUI
 * ({@code content://org.lineageos.hibreak.parts.sleepphoto/current}).
 */
public class SleepPhotoProvider extends ContentProvider {
    static final String AUTHORITY = "org.lineageos.hibreak.parts.sleepphoto";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Context context = getContext();
        if (context == null) throw new FileNotFoundException("No context");
        if (!"r".equals(mode)) throw new SecurityException("Read-only provider");
        File current = SleepPhotoManager.currentFile(context);
        if (current == null || !current.isFile()) {
            throw new FileNotFoundException("No sleep photo selected");
        }
        return ParcelFileDescriptor.open(current, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}

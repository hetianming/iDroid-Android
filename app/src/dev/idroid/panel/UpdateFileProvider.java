// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Exposes the downloaded update APK to the system installer via a content:// URI, so the app
 * can hand the package over to Android's own install confirmation screen without root.
 * The APK lives in this app's cache dir; only this provider (not exported) can serve it, and
 * a short-lived read permission is granted with the ACTION_VIEW intent's flags.
 */
public final class UpdateFileProvider extends ContentProvider {
    public static final String AUTHORITY = "dev.idroid.panel.custom1.updateprovider";
    public static final String APK_NAME = "update_latest.apk";

    public static Uri apkUri() {
        return Uri.parse("content://" + AUTHORITY + "/" + APK_NAME);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read-only");
        File apk = new File(getContext().getCacheDir(), APK_NAME);
        if (!apk.exists()) throw new FileNotFoundException("no update package: " + apk);
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        ParcelFileDescriptor pfd = openFile(uri, mode);
        return new AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}

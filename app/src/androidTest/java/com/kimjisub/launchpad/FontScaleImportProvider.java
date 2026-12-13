package com.kimjisub.launchpad;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A real document provider that can pause either the name lookup or the file open.
 * It runs in the test APK's own process, where the app's dependencies (Kotlin included) are not
 * loaded, so it uses only platform classes.
 */
public class FontScaleImportProvider extends ContentProvider {
    private volatile CountDownLatch gate = new CountDownLatch(0);
    private volatile boolean waiting = false;
    private volatile boolean holdName = false;

    private File archive() { return new File(getContext().getCacheDir(), "font-scale-import.zip"); }

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        switch (method) {
            case "prepare": {
                gate.countDown();
                byte[] bytes = extras == null ? null : extras.getByteArray("archive");
                if (bytes == null) throw new IllegalArgumentException("No archive");
                try (FileOutputStream out = new FileOutputStream(archive())) {
                    out.write(bytes);
                } catch (IOException e) {
                    throw new IllegalStateException("Archive not written", e);
                }
                holdName = "name".equals(arg);
                waiting = false;
                gate = new CountDownLatch(1);
                return Bundle.EMPTY;
            }
            case "release":
                gate.countDown();
                return Bundle.EMPTY;
            case "status": {
                Bundle status = new Bundle();
                status.putBoolean("waiting", waiting);
                return status;
            }
            default:
                throw new IllegalArgumentException("Unknown command: " + method);
        }
    }

    private void pause() {
        waiting = true;
        try {
            if (!gate.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("Import fixture was not released");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Import fixture interrupted", e);
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        if (holdName) pause();
        String[] columns = projection != null ? projection
            : new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            row[i] = OpenableColumns.DISPLAY_NAME.equals(columns[i]) ? "font-scale-import.zip" : archive().length();
        }
        MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(row);
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!holdName) pause();
        return ParcelFileDescriptor.open(archive(), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return "application/zip"; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException("Read only"); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}

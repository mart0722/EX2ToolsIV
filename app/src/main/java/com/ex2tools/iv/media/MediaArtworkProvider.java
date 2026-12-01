package com.ex2tools.iv.media;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Serves cover art to the MediaCenter process. The provider is exported so
 * that ecarx.xsf.mediacenter (a different UID) can open the image.
 */
public final class MediaArtworkProvider extends ContentProvider {

    static final String AUTHORITY = "com.ex2tools.iv.mediabridge.artwork";
    static final String DIRECTORY = "mediabridge_artwork";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty() || name.contains("..") || name.contains("/")
                || name.contains("\\")) {
            throw new FileNotFoundException("invalid artwork name");
        }
        if (getContext() == null) throw new FileNotFoundException("no context");
        File dir = new File(getContext().getFilesDir(), DIRECTORY);
        File file = new File(dir, name);
        if (!file.isFile()) throw new FileNotFoundException(name);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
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

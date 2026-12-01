package com.ex2tools.iv.media;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;

/** Cover art cache used by MediaCenter and the bridge. */
final class MediaArtwork {

    private static final int MAX_SIDE = 512;
    private static final int KEEP = 10;

    private MediaArtwork() {
    }

    static File dir(Context context) {
        File dir = new File(context.getFilesDir(), MediaArtworkProvider.DIRECTORY);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        return dir;
    }

    static Uri save(Context context, MediaMetadata metadata, String key) {
        if (metadata == null) return null;
        Bitmap bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bitmap == null) bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (bitmap == null) bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (bitmap == null) {
            Uri source = uri(metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI));
            if (source == null) source = uri(metadata.getString(MediaMetadata.METADATA_KEY_ART_URI));
            if (source == null) source = uri(metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI));
            if (source != null && ("content".equals(source.getScheme())
                    || "file".equals(source.getScheme()))) {
                try (InputStream in = context.getContentResolver().openInputStream(source)) {
                    if (in != null) bitmap = BitmapFactory.decodeStream(in);
                } catch (Throwable ignored) {
                }
            }
        }
        if (bitmap == null) return null;

        File dir = dir(context);
        if (dir == null) return null;
        String name = "art_" + shortUuid(key) + ".png";
        File file = new File(dir, name);
        Bitmap scaled = bitmap;
        int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (max > MAX_SIDE) {
            float ratio = (float) MAX_SIDE / max;
            int w = Math.max(1, (int) (bitmap.getWidth() * ratio));
            int h = Math.max(1, (int) (bitmap.getHeight() * ratio));
            scaled = Bitmap.createScaledBitmap(bitmap, w, h, true);
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            scaled.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (Throwable t) {
            file.delete();
            return null;
        } finally {
            if (scaled != bitmap) scaled.recycle();
        }
        prune(dir, name);
        return Uri.parse("content://" + MediaArtworkProvider.AUTHORITY + "/" + name);
    }

    private static Uri uri(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            return Uri.parse(value);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String shortUuid(String key) {
        try {
            return UUID.nameUUIDFromBytes(key.getBytes("UTF-8")).toString().substring(0, 12);
        } catch (Throwable t) {
            return Integer.toHexString(key == null ? 0 : key.hashCode());
        }
    }

    private static void prune(File dir, String keep) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= KEEP) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        int remove = files.length - KEEP;
        for (File file : files) {
            if (remove <= 0) break;
            if (file.getName().equals(keep)) continue;
            if (file.delete()) remove--;
        }
    }
}

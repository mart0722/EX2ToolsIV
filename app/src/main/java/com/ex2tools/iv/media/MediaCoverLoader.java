package com.ex2tools.iv.media;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.ex2tools.iv.LogStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Обложки из MediaMetadata: bitmap / content|file URI / http(s).
 * Сетевые URI (Geely Sound → Яндекс/Звук) качаются в кэш и отдаются повторно без сети.
 */
public final class MediaCoverLoader {
    private static final int MAX_SIDE = 512;
    private static final int CONNECT_MS = 4_000;
    private static final int READ_MS = 8_000;
    private static final String CACHE_DIR = "media_cover_http";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "media-cover");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback {
        void onCover(Bitmap bitmap);
    }

    private MediaCoverLoader() {
    }

    /** Первый доступный art URI из метаданных (для отпечатка UI). */
    public static String artUri(MediaMetadata metadata) {
        if (metadata == null) return "";
        for (String key : new String[] {
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) {
            String value = metadata.getString(key);
            if (value != null && !value.isEmpty()) return value;
        }
        return "";
    }

    /**
     * Синхронно: bitmap из сессии, content/file, либо уже скачанный http-кэш.
     * Сеть не трогает — для UI-потока.
     */
    public static Bitmap decodeCached(Context context, MediaMetadata metadata) {
        if (metadata == null) return null;
        Bitmap embedded = embedded(metadata);
        if (embedded != null) return embedded;
        Uri uri = firstUri(metadata);
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if ("content".equalsIgnoreCase(scheme) || "file".equalsIgnoreCase(scheme)) {
            return openLocal(context, uri);
        }
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            File cached = cacheFile(context, uri.toString());
            if (cached != null && cached.isFile() && cached.length() > 0) {
                return decodeFile(cached);
            }
        }
        return null;
    }

    /**
     * Синхронно, с сетью при необходимости. Вызывать с фонового потока
     * (MediaBridge).
     */
    public static Bitmap decodeBlocking(Context context, MediaMetadata metadata) {
        Bitmap cached = decodeCached(context, metadata);
        if (cached != null) return cached;
        Uri uri = firstUri(metadata);
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return null;
        }
        return download(context, uri.toString());
    }

    /**
     * Если обложки ещё нет в кэше, качает http(s) в фоне и зовёт {@code done}
     * на main (bitmap может быть null при ошибке).
     */
    public static void prefetch(Context context, MediaMetadata metadata, Callback done) {
        if (metadata == null || done == null) return;
        if (embedded(metadata) != null) return;
        Uri uri = firstUri(metadata);
        if (uri == null) return;
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return;
        String url = uri.toString();
        File cached = cacheFile(context, url);
        if (cached != null && cached.isFile() && cached.length() > 0) {
            Bitmap bitmap = decodeFile(cached);
            if (bitmap != null) MAIN.post(() -> done.onCover(bitmap));
            return;
        }
        Context app = context.getApplicationContext();
        IO.execute(() -> {
            Bitmap bitmap = download(app, url);
            MAIN.post(() -> done.onCover(bitmap));
        });
    }

    private static Bitmap embedded(MediaMetadata metadata) {
        Bitmap b = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return b;
    }

    private static Uri firstUri(MediaMetadata metadata) {
        for (String key : new String[] {
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) {
            String value = metadata.getString(key);
            if (value == null || value.isEmpty()) continue;
            try {
                return Uri.parse(value);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Bitmap openLocal(Context context, Uri uri) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            return BitmapFactory.decodeStream(in);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap download(Context context, String url) {
        File dest = cacheFile(context, url);
        if (dest == null) return null;
        if (dest.isFile() && dest.length() > 0) return decodeFile(dest);
        File tmp = new File(dest.getAbsolutePath() + ".tmp");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(READ_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "EX2ToolsIV");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                LogStore.add(context, "media cover http " + code + " for " + shortUrl(url));
                return null;
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.getFD().sync();
            }
            if (!tmp.renameTo(dest)) {
                if (dest.exists()) dest.delete();
                if (!tmp.renameTo(dest)) {
                    tmp.delete();
                    return null;
                }
            }
            return scaleDown(decodeFile(dest), dest);
        } catch (Throwable t) {
            LogStore.add(context, "media cover download: " + t.getClass().getSimpleName()
                    + " " + shortUrl(url));
            if (tmp.exists()) tmp.delete();
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Bitmap scaleDown(Bitmap bitmap, File file) {
        if (bitmap == null) return null;
        int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (max <= MAX_SIDE) return bitmap;
        float ratio = (float) MAX_SIDE / max;
        int w = Math.max(1, Math.round(bitmap.getWidth() * ratio));
        int h = Math.max(1, Math.round(bitmap.getHeight() * ratio));
        Bitmap scaled = Bitmap.createScaledBitmap(bitmap, w, h, true);
        if (scaled != bitmap) bitmap.recycle();
        try (FileOutputStream out = new FileOutputStream(file)) {
            scaled.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } catch (Throwable ignored) {
        }
        return scaled;
    }

    private static Bitmap decodeFile(File file) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            int max = Math.max(opts.outWidth, opts.outHeight);
            int sample = 1;
            while (max / sample > MAX_SIDE * 2) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static File cacheFile(Context context, String url) {
        File dir = new File(context.getCacheDir(), CACHE_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        String name;
        try {
            name = UUID.nameUUIDFromBytes(url.getBytes("UTF-8")).toString();
        } catch (Throwable t) {
            name = Integer.toHexString(url.hashCode());
        }
        return new File(dir, name + ".img");
    }

    private static String shortUrl(String url) {
        if (url == null) return "";
        return url.length() <= 96 ? url : url.substring(0, 96) + "…";
    }
}

package com.ex2tools.iv.apps;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * XAPK / APKS / APKM archive: a base APK plus split APKs and optional OBB files.
 *
 * The archive is unpacked into a private cache directory. The caller must call
 * {@link #close()} after the PackageInstaller session has copied the files.
 */
public final class SplitApkArchive implements AutoCloseable {

    public final File source;
    public final File dir;
    public final List<File> apks;
    public final File base;
    public final ApkInfo info;
    public final List<Obb> obbs;

    public static final class Obb {
        public final File file;
        public final String name;

        Obb(File file, String name) {
            this.file = file;
            this.name = name;
        }
    }

    private SplitApkArchive(File source, File dir, List<File> apks, File base,
                            ApkInfo info, List<Obb> obbs) {
        this.source = source;
        this.dir = dir;
        this.apks = apks;
        this.base = base;
        this.info = info;
        this.obbs = obbs;
    }

    public static boolean isArchive(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".xapk") || name.endsWith(".apks") || name.endsWith(".apkm");
    }

    public static SplitApkArchive open(Context context, File archive) throws Exception {
        Context c = context.getApplicationContext();
        File dir = new File(c.getCacheDir(), "split_" + System.currentTimeMillis());
        if (!dir.mkdirs()) throw new IOException("split cache unavailable");

        List<File> apks = new ArrayList<>();
        Map<File, String> entryNames = new HashMap<>();
        List<Obb> obbs = new ArrayList<>();
        int apkIndex = 0;
        int obbIndex = 0;
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry == null || entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".apk")) {
                    File out = new File(dir, "apk_" + (apkIndex++) + ".apk");
                    copy(zip.getInputStream(entry), out);
                    apks.add(out);
                    entryNames.put(out, lower);
                } else if (lower.startsWith("android/obb/") && lower.endsWith(".obb")) {
                    File out = new File(dir, "obb_" + (obbIndex++) + ".obb");
                    copy(zip.getInputStream(entry), out);
                    obbs.add(new Obb(out, new File(name).getName()));
                }
            }
        } catch (Exception e) {
            deleteTree(dir);
            throw e;
        }

        if (apks.isEmpty()) {
            deleteTree(dir);
            throw new IOException("no APK files in archive");
        }

        PackageManager pm = c.getPackageManager();
        int flags = PackageManager.GET_ACTIVITIES | PackageManager.GET_META_DATA
                | PackageManager.GET_SIGNATURES;

        // bundletool .apks archives contain both splits/ and standalones/.
        // Installing both sets at once is invalid, so prefer the split set and
        // fall back to a single standalone APK matching the device ABI.
        List<File> splitSet = new ArrayList<>();
        List<File> standaloneSet = new ArrayList<>();
        for (File apk : apks) {
            String entry = entryNames.get(apk);
            if (entry == null) continue;
            if (entry.startsWith("splits/")) splitSet.add(apk);
            else if (entry.startsWith("standalones/")) standaloneSet.add(apk);
        }

        List<File> pool = apks;
        File base;
        if (!splitSet.isEmpty()) {
            pool = splitSet;
            base = pickBase(pm, flags, pool, entryNames);
        } else if (!standaloneSet.isEmpty()) {
            base = pickStandalone(pm, flags, standaloneSet, entryNames);
            pool = base == null ? standaloneSet : Collections.singletonList(base);
        } else {
            base = pickBase(pm, flags, pool, entryNames);
        }
        if (base == null) {
            deleteTree(dir);
            throw new IOException("base APK not found");
        }
        PackageInfo baseInfo = pm.getPackageArchiveInfo(base.getAbsolutePath(), flags);
        String packageName = baseInfo == null ? null : baseInfo.packageName;
        if (packageName == null) {
            deleteTree(dir);
            throw new IOException("base APK is unreadable");
        }

        List<File> selected = new ArrayList<>();
        selected.add(base);
        for (File apk : pool) {
            if (apk == base) continue;
            PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (pi != null && packageName.equals(pi.packageName) && compatibleSplit(pi)) {
                selected.add(apk);
            }
        }

        ApkInfo info = AppsRepository.inspect(c, base);
        return new SplitApkArchive(archive, dir, selected, base, info, obbs);
    }

    @Override
    public void close() {
        deleteTree(dir);
    }

    /**
     * Picks the base APK of a split set. Entry names are checked first because
     * some Android versions leave PackageInfo.splitNames empty, and APKPure
     * names splits config.*.apk while the base keeps the package name.
     */
    private static File pickBase(PackageManager pm, int flags, List<File> pool,
                                 Map<File, String> entryNames) {
        File best = null;
        int bestScore = 0;
        for (File apk : pool) {
            PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (pi == null || pi.packageName == null) continue;
            String entry = entryNames.getOrDefault(apk,
                    apk.getName().toLowerCase(Locale.ROOT));
            String fileName = entry.substring(entry.lastIndexOf('/') + 1);
            int score = 0;
            if (fileName.equals("base.apk") || fileName.equals("base-master.apk")) {
                score += 100;
            }
            if (!fileName.startsWith("config.") && !fileName.startsWith("split_")) {
                score += 40;
            }
            if (pi.splitNames == null || pi.splitNames.length == 0) score += 20;
            if (score > bestScore) {
                bestScore = score;
                best = apk;
            }
        }
        return best;
    }

    private static File pickStandalone(PackageManager pm, int flags, List<File> pool,
                                       Map<File, String> entryNames) {
        File fallback = null;
        for (File apk : pool) {
            PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (pi == null || pi.packageName == null) continue;
            if (fallback == null) fallback = apk;
            String entry = entryNames.getOrDefault(apk, "").toLowerCase(Locale.ROOT);
            for (String abi : Build.SUPPORTED_ABIS) {
                if (entry.contains(abi.toLowerCase(Locale.ROOT))) return apk;
                String alt = abi.replace('_', '-').toLowerCase(Locale.ROOT);
                if (entry.contains(alt)) return apk;
            }
        }
        return fallback;
    }

    /**
     * Skipping splits for an unsupported CPU prevents PackageInstaller from
     * rejecting the whole XAPK on units whose archive contains several ABIs.
     */
    private static boolean compatibleSplit(PackageInfo info) {
        if (info.splitNames == null) return true;
        for (String split : info.splitNames) {
            if (split == null || !split.startsWith("config.")) continue;
            String abi = split.substring("config.".length()).replace('_', '-');
            if (!isAbi(abi)) continue;
            boolean supported = false;
            for (String device : Build.SUPPORTED_ABIS) {
                if (device.replace('_', '-').equalsIgnoreCase(abi)) {
                    supported = true;
                    break;
                }
            }
            if (!supported) return false;
        }
        return true;
    }

    private static boolean isAbi(String value) {
        return value.equals("arm64-v8a") || value.equals("armeabi-v7a")
                || value.equals("armeabi") || value.equals("x86")
                || value.equals("x86-64") || value.equals("mips")
                || value.equals("mips64") || value.equals("riscv64");
    }

    private static void copy(InputStream in, File target) throws IOException {
        if (in == null) throw new IOException("archive entry unavailable");
        try (InputStream input = in;
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            out.flush();
        }
    }

    private static void deleteTree(File file) {
        if (file == null) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteTree(child);
            }
        }
        file.delete();
    }
}

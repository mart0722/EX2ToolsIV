package com.ex2tools.iv.plugin;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import com.ex2tools.iv.R;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Состояние системного SystemUI-плагина com.flyme.auto.systemuiplugin.
 *
 * <p>Нужно, чтобы не перезаписывать чужой плагин (Sapo Central / Ar Digital,
 * Star UI, Tafi и т.п.) и не запускать перезапуск SystemUI на пробуждении ГУ:
 * вендорский SystemUIHeartbeat перезагружает ГУ при смене PID SystemUI.</p>
 */
public final class PluginState {

    public enum Kind {
        /** Установлен наш плагин актуальной ревизии. */
        OWN_OK,
        /** Установлен наш плагин, но ревизия старее текущей. */
        OWN_OLD_REV,
        /** Наш плагин ещё не устанавливался (factory-плагин, без чужих следов). */
        NOT_PATCHED,
        /** Чужой плагин/ bind от Sapo Central (com.ex.auto, Ar Digital/HvacDigital). */
        FOREIGN_SAPO,
        /** Чужой плагин Star UI. */
        FOREIGN_STARUI,
        /** Другой чужой плагин/ bind. */
        FOREIGN_OTHER,
        /** Пакет/APK недоступен или не читается. */
        MISSING
    }

    private static final String PKG = SystemUiPluginPatcher.PKG;
    private static final int MATCH_FACTORY_ONLY = 0x00200000;
    private static final String SAPO_PKG = "com.ex.auto";
    private static final String STARUI_PKG = "br.com.starapps.starui";
    private static final String TAFI_PKG = "vn.tht.meowmeow";
    private static final String STARUI_MARKER = "assets/starapps/plugin.properties";

    private final Kind kind;
    private final String detail;

    private PluginState(Kind kind, String detail) {
        this.kind = kind;
        this.detail = detail == null ? "" : detail;
    }

    public Kind kind() {
        return kind;
    }

    public String detail() {
        return detail;
    }

    public boolean isForeign() {
        return kind == Kind.FOREIGN_SAPO || kind == Kind.FOREIGN_STARUI || kind == Kind.FOREIGN_OTHER;
    }

    /** Можно устанавливать/обновлять наш плагин. */
    public boolean needsInstall() {
        return kind == Kind.NOT_PATCHED || kind == Kind.OWN_OLD_REV;
    }

    public String describe(Context c) {
        if (kind == Kind.FOREIGN_SAPO) return c.getString(R.string.sysui_conflict_source_sapo);
        if (kind == Kind.FOREIGN_STARUI) return c.getString(R.string.sysui_conflict_source_starui);
        if (kind == Kind.FOREIGN_OTHER) return c.getString(R.string.sysui_conflict_source_other);
        return kind.name();
    }

    public String conflictMessage(Context c) {
        return c.getString(R.string.sysui_conflict_message, describe(c));
    }

    private static boolean isInstalled(PackageManager pm, String pkg) {
        try {
            pm.getApplicationInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static PluginState detect(Context c) {
        if (c == null) return new PluginState(Kind.MISSING, "no context");
        try {
            Context app = c.getApplicationContext();
            if (app == null) app = c;
            PackageManager pm = app.getPackageManager();
            boolean sapoInstalled = isInstalled(pm, SAPO_PKG);
            boolean staruiInstalled = isInstalled(pm, STARUI_PKG);
            boolean tafiInstalled = isInstalled(pm, TAFI_PKG);

            ApplicationInfo info = pm.getApplicationInfo(PKG, 0);
            boolean updated = (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            String sourceDir = info.sourceDir;
            if (sourceDir == null || sourceDir.isEmpty()) {
                return new PluginState(Kind.MISSING, "sourceDir empty");
            }
            File apk = new File(sourceDir);
            if (!apk.isFile() || !apk.canRead()) {
                return new PluginState(Kind.MISSING, "apk unreadable: " + sourceDir);
            }

            MountInfo mount = findMount(sourceDir);
            boolean ex2LegacyMount = mount != null && isEx2MountSource(mount.source);

            String rev = null;
            boolean starMarker = false;
            try (ZipFile zip = new ZipFile(apk)) {
                ZipEntry marker = zip.getEntry(SystemUiPluginPatcher.MARKER);
                if (marker != null) {
                    rev = readRevision(zip, marker);
                }
                starMarker = zip.getEntry(STARUI_MARKER) != null;
            } catch (Throwable t) {
                return new PluginState(Kind.MISSING, "apk parse failed: " + t.getMessage());
            }

            if (mount != null && !ex2LegacyMount) {
                String where = mount.mountPoint + " <- " + mount.source;
                String lower = where.toLowerCase();
                if (lower.contains("sapo") || lower.contains("com.ex.auto")) {
                    return new PluginState(Kind.FOREIGN_SAPO, where);
                }
                if (starMarker) return new PluginState(Kind.FOREIGN_STARUI, where);
                if (sapoInstalled) return new PluginState(Kind.FOREIGN_SAPO, where);
                if (staruiInstalled) return new PluginState(Kind.FOREIGN_STARUI, where);
                return new PluginState(Kind.FOREIGN_OTHER, where);
            }

            if (rev != null) {
                if (String.valueOf(SystemUiPluginPatcher.PATCH_REV).equals(rev.trim())) {
                    return new PluginState(Kind.OWN_OK, "rev=" + rev);
                }
                return new PluginState(Kind.OWN_OLD_REV, "rev=" + rev);
            }

            if (starMarker || staruiInstalled) {
                return new PluginState(Kind.FOREIGN_STARUI, starMarker ? "starui marker" : "starui package");
            }
            if (updated) {
                if (sapoInstalled) return new PluginState(Kind.FOREIGN_SAPO, "foreign update");
                if (tafiInstalled) return new PluginState(Kind.FOREIGN_OTHER, "tafi update");
                return new PluginState(Kind.FOREIGN_OTHER, "foreign update without ex2 marker");
            }
            // Только factory-плагин: наш ещё не устанавливался.
            return new PluginState(Kind.NOT_PATCHED, "factory");
        } catch (PackageManager.NameNotFoundException e) {
            return new PluginState(Kind.MISSING, "package not found");
        } catch (Throwable t) {
            return new PluginState(Kind.MISSING, String.valueOf(t));
        }
    }

    private static String readRevision(ZipFile zip, ZipEntry entry) {
        try (InputStream in = zip.getInputStream(entry)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
                if (out.size() > 4096) break;
            }
            String text = out.toString("UTF-8");
            for (String line : text.split("\\r?\\n")) {
                if (line.startsWith("rev=")) return line.substring(4).trim();
            }
            return "";
        } catch (Throwable t) {
            return null;
        }
    }

    private static final class MountInfo {
        final String source;
        final String mountPoint;

        MountInfo(String source, String mountPoint) {
            this.source = source;
            this.mountPoint = mountPoint;
        }
    }

    /**
     * Ищет bind-mount поверх APK плагина или его каталога. Обычные системные
     * монтирования (/data, /system и т.п.) не считаются.
     */
    private static MountInfo findMount(String apkPath) {
        File apk = new File(apkPath);
        String dir = apk.getParent();
        if (dir == null) return null;
        File mounts = new File("/proc/mounts");
        if (!mounts.isFile() || !mounts.canRead()) return null;
        try (BufferedReader reader = new BufferedReader(new FileReader(mounts))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split("\\s+");
                if (parts.length < 3) continue;
                String source = unescape(parts[0]);
                String point = unescape(parts[1]);
                if (point.equals(apkPath) || point.equals(dir)
                        || point.startsWith(dir + "/")) {
                    return new MountInfo(source, point);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isEx2MountSource(String source) {
        String s = source == null ? "" : source.toLowerCase();
        return s.contains("hvac-digital") || s.contains("ex2tools") || s.contains("plugin-fallback");
    }

    private static String unescape(String value) {
        if (value == null || value.indexOf('\\') < 0) return value == null ? "" : value;
        String octal = value.replace("\\040", " ").replace("\\011", "\t")
                .replace("\\012", "\n").replace("\\134", "\\");
        return octal;
    }
}

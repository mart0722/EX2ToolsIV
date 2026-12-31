package com.ex2tools.iv.apps;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.car.PrivShell;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ART compile как у Sapo (EX Sapo Central):
 * <ul>
 *   <li>статус: {@code dumpsys package $p | grep 'status=' | head -1}</li>
 *   <li>режим задаёт пользователь: {@code speed-profile} или {@code speed}</li>
 *   <li>{@code speed}/{@code everything} закрывают оба режима</li>
 *   <li>{@code speed-profile}/{@code everything-profile} закрывают только {@code speed-profile} при ref-профиле</li>
 *   <li>если выбран {@code speed-profile}, но профиля нет — запасной {@code speed}</li>
 * </ul>
 */
public final class AppOptimize {

    private static final Pattern STATUS = Pattern.compile("status=([A-Za-z0-9-]+)");
    private static final Pattern PKG_NAME = Pattern.compile(
            "^[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+$");

    private AppOptimize() {
    }

    public static final class Entry {
        public final String packageName;
        public final String label;
        public final Drawable icon;
        public final String status;
        public final boolean optimized;
        public final boolean busy;
        public final boolean hasProfile;

        public Entry(String packageName, String label, Drawable icon,
                     String status, boolean optimized, boolean busy, boolean hasProfile) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
            this.status = status;
            this.optimized = optimized;
            this.busy = busy;
            this.hasProfile = hasProfile;
        }

        public Entry withBusy(boolean value) {
            return new Entry(packageName, label, icon, status, optimized, value, hasProfile);
        }

        public Entry withStatus(String newStatus, boolean newOptimized, boolean newHasProfile) {
            return new Entry(packageName, label, icon, newStatus, newOptimized, false, newHasProfile);
        }
    }

    public static List<Entry> loadUserApps(Context context) {
        Context app = context.getApplicationContext();
        PackageManager pm = app.getPackageManager();
        List<PackageInfo> packages;
        try {
            packages = pm.getInstalledPackages(0);
        } catch (Throwable t) {
            LogStore.add(app, "app optimize list failed: " + t);
            return Collections.emptyList();
        }

        List<String> pkgs = new ArrayList<>();
        Map<String, PackageInfo> byPkg = new HashMap<>();
        for (PackageInfo pi : packages) {
            if (pi == null || pi.applicationInfo == null || pi.packageName == null) continue;
            ApplicationInfo ai = pi.applicationInfo;
            boolean system = (ai.flags & (ApplicationInfo.FLAG_SYSTEM
                    | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            if (system) continue;
            if (!PKG_NAME.matcher(pi.packageName).matches()) continue;
            pkgs.add(pi.packageName);
            byPkg.put(pi.packageName, pi);
        }
        Collections.sort(pkgs, String.CASE_INSENSITIVE_ORDER);

        Map<String, Snapshot> snaps = readSnapshots(app, pkgs);
        List<Entry> out = new ArrayList<>();
        for (String pkg : pkgs) {
            PackageInfo pi = byPkg.get(pkg);
            if (pi == null) continue;
            ApplicationInfo ai = pi.applicationInfo;
            String label;
            try {
                label = pm.getApplicationLabel(ai).toString();
            } catch (Throwable t) {
                label = pkg;
            }
            Drawable icon = null;
            try {
                icon = pm.getApplicationIcon(ai);
            } catch (Throwable ignored) {
            }
            Snapshot snap = snaps.get(pkg);
            if (snap == null) snap = Snapshot.unknown(pkg);
            boolean done = meetsMode(snap.status, snap.hasProfile, Prefs.appsOptimizeMode(app));
            out.add(new Entry(pkg, label, icon, snap.status, done, false, snap.hasProfile));
        }
        Collections.sort(out, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label));
        return out;
    }

    public static Entry optimize(Context context, Entry entry) {
        Context app = context.getApplicationContext();
        String pkg = entry.packageName;
        String mode = Prefs.appsOptimizeMode(app);
        String cmd = "cmd package compile -m " + mode + " -f " + pkg
                + " 2>&1; am force-stop " + pkg + " >/dev/null 2>&1 || true";
        PrivShell.Result result = PrivShell.exec(cmd, 180_000);
        LogStore.add(app, "app optimize " + pkg + " mode=" + mode
                + " via=" + result.via + " out=" + trim(result.output));

        Snapshot snap = readOne(app, pkg);
        if (!meetsMode(snap.status, snap.hasProfile, mode)
                && Prefs.OPTIMIZE_SPEED_PROFILE.equals(mode)) {
            // speed-profile без профиля или если режим не закрепился — полный speed.
            result = PrivShell.exec("cmd package compile -m speed -f " + pkg
                    + " 2>&1; am force-stop " + pkg + " >/dev/null 2>&1 || true", 180_000);
            LogStore.add(app, "app optimize fallback speed " + pkg
                    + " via=" + result.via + " out=" + trim(result.output));
            snap = readOne(app, pkg);
        }
        boolean done = meetsMode(snap.status, snap.hasProfile, Prefs.appsOptimizeMode(app));
        return entry.withStatus(snap.status, done, snap.hasProfile);
    }

    static boolean meetsMode(String status, boolean hasProfile, String mode) {
        if (status == null) return false;
        if ("speed".equals(status) || "everything".equals(status)) return true;
        if (Prefs.OPTIMIZE_SPEED.equals(mode)) return false;
        if ("speed-profile".equals(status) || "everything-profile".equals(status)) {
            return hasProfile;
        }
        return false;
    }

    private static Snapshot readOne(Context app, String pkg) {
        Map<String, Snapshot> map = readSnapshots(app, Collections.singletonList(pkg));
        Snapshot snap = map.get(pkg);
        return snap != null ? snap : Snapshot.unknown(pkg);
    }

    /**
     * Один shell-проход как у Sapo: размеры apk/odex/профилей + первая строка status=.
     */
    private static Map<String, Snapshot> readSnapshots(Context app, List<String> pkgs) {
        Map<String, Snapshot> out = new HashMap<>();
        if (pkgs.isEmpty()) return out;

        StringBuilder list = new StringBuilder();
        for (String pkg : pkgs) {
            if (list.length() > 0) list.append(' ');
            list.append(pkg);
        }
        String script = ""
                + "for p in " + list + "; do\n"
                + "  apk=$(pm path $p 2>/dev/null | sed -n 's/^package://p' | head -1)\n"
                + "  [ -z \"$apk\" ] && continue\n"
                + "  dir=${apk%/*}\n"
                + "  sa=$(stat -c %s \"$apk\" 2>/dev/null)\n"
                + "  so=$(stat -c %s \"$dir/oat/arm64/base.odex\" 2>/dev/null)\n"
                + "  sp=$(stat -c %s \"/data/misc/profiles/ref/$p/primary.prof\" 2>/dev/null)\n"
                + "  sc=$(stat -c %s \"/data/misc/profiles/cur/0/$p/primary.prof\" 2>/dev/null)\n"
                + "  raw=$(dumpsys package \"$p\" 2>/dev/null | grep 'status=' | head -1)\n"
                + "  echo \"$p|$sa|$so|$sp|$sc|$raw\"\n"
                + "done\n";
        int timeoutMs = Math.max(30_000, pkgs.size() * 2_500);
        String dump = PrivShell.run(script, timeoutMs);
        if (dump == null || dump.isEmpty()) {
            LogStore.add(app, "app optimize status dump empty");
            return out;
        }
        for (String line : dump.split("\n")) {
            if (line == null) continue;
            String trimmed = line.trim();
            if (trimmed.isEmpty() || !trimmed.contains("|")) continue;
            String[] parts = trimmed.split("\\|", 6);
            if (parts.length < 6) continue;
            String pkg = parts[0].trim();
            if (!PKG_NAME.matcher(pkg).matches()) continue;
            long apkBytes = parseLong(parts[1]);
            long odexBytes = parseLong(parts[2]);
            long refProf = parseLong(parts[3]);
            long curProf = parseLong(parts[4]);
            String raw = parts[5] == null ? "" : parts[5].trim();
            out.put(pkg, classify(pkg, apkBytes, odexBytes, refProf, curProf, raw));
        }
        return out;
    }

    /** Классификация как {@code y0.ja.c} у Sapo. */
    static Snapshot classify(String pkg, long apkBytes, long odexBytes,
                             long refProf, long curProf, String linhaDexopt) {
        boolean hasProfile = refProf > 0 || curProf > 0;
        String filter = extractStatus(linhaDexopt);
        if (filter != null) {
            switch (filter) {
                case "speed":
                case "everything":
                    return new Snapshot(pkg, filter, true, hasProfile);
                case "speed-profile":
                case "everything-profile":
                    // Sapo: profile-status считается OTIMIZADO только при ref-профиле.
                    if (refProf > 0) {
                        return new Snapshot(pkg, filter, true, true);
                    }
                    return new Snapshot(pkg, filter, false, hasProfile);
                case "verify":
                case "quicken":
                case "extract":
                case "assume-verified":
                case "run-from-apk":
                case "run-from-vdex-fallback":
                    return new Snapshot(pkg, filter, false, hasProfile);
                default:
                    break;
            }
        }
        // Heuristic Sapo: крошечный odex без профиля → не оптимизировано.
        if (apkBytes > 0 && refProf == 0 && odexBytes * 20L < apkBytes) {
            return new Snapshot(pkg, filter == null ? "weak-odex" : filter, false, hasProfile);
        }
        return new Snapshot(pkg, filter == null ? "unknown" : filter, false, hasProfile);
    }

    static String extractStatus(String linha) {
        if (linha == null || linha.isEmpty()) return null;
        Matcher m = STATUS.matcher(linha);
        if (!m.find()) return null;
        return m.group(1).toLowerCase(Locale.US);
    }

    private static long parseLong(String text) {
        if (text == null) return 0L;
        String t = text.trim();
        if (t.isEmpty()) return 0L;
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String trim(String text) {
        if (text == null) return "";
        String t = text.trim().replace('\n', ' ');
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }

    static final class Snapshot {
        final String packageName;
        final String status;
        final boolean optimized;
        final boolean hasProfile;

        Snapshot(String packageName, String status, boolean optimized, boolean hasProfile) {
            this.packageName = packageName;
            this.status = status;
            this.optimized = optimized;
            this.hasProfile = hasProfile;
        }

        static Snapshot unknown(String pkg) {
            return new Snapshot(pkg, "unknown", false, false);
        }
    }
}

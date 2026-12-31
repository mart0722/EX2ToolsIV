package com.ex2tools.iv.home;

import android.content.Context;
import android.content.SharedPreferences;

import com.ex2tools.iv.Prefs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Настройки лаунчера: набор из 6 кнопок первого экрана и пакеты музыки/навигатора. */
public final class HomeConfig {

    public static final int MAIN_COUNT = 6;
    private static final String KEY_MAIN = "home_main_tiles";
    private static final String KEY_NAV_PKG = "home_nav_pkg";
    private static final String KEY_MUSIC_PKG = "home_music_pkg";
    public static final String DEFAULT_NAV_PKG = "ru.yandex.yandexnavi";
    public static final String DEFAULT_MUSIC_PKG = "ru.yandex.music";

    private HomeConfig() {
    }

    public static List<String> mainTiles(Context c) {
        List<String> result = new ArrayList<>();
        String raw = Prefs.get(c).getString(KEY_MAIN, "");
        if (raw != null && !raw.isEmpty()) {
            for (String id : raw.split(",")) {
                if (HomeTiles.get(id) != null && !result.contains(id)) result.add(id);
            }
        }
        if (result.size() != MAIN_COUNT) {
            result = new ArrayList<>(Arrays.asList(HomeTiles.DEFAULT_MAIN));
        }
        return result;
    }

    /** Ставит кнопку в слот; если она уже есть в другом слоте — меняет их местами. */
    public static void setMainTile(Context c, int slot, String id) {
        List<String> tiles = mainTiles(c);
        if (slot < 0 || slot >= tiles.size() || HomeTiles.get(id) == null) return;
        int existing = tiles.indexOf(id);
        if (existing >= 0) tiles.set(existing, tiles.get(slot));
        tiles.set(slot, id);
        save(c, tiles);
    }

    public static void resetMainTiles(Context c) {
        Prefs.get(c).edit().remove(KEY_MAIN).apply();
    }

    private static void save(Context c, List<String> tiles) {
        SharedPreferences.Editor e = Prefs.get(c).edit();
        e.putString(KEY_MAIN, String.join(",", tiles));
        e.apply();
    }

    public static String navPackage(Context c) {
        return Prefs.get(c).getString(KEY_NAV_PKG, DEFAULT_NAV_PKG);
    }

    /** Навигатор для слота рабочего стола; null или пусто — вернуть выбор по умолчанию. */
    public static void setNavPackage(Context c, String pkg) {
        SharedPreferences.Editor e = Prefs.get(c).edit();
        if (pkg == null || pkg.isEmpty()) e.remove(KEY_NAV_PKG); else e.putString(KEY_NAV_PKG, pkg);
        e.apply();
    }

    private static final String KEY_NAV_EMBED = "home_nav_embed";

    /** Желание пользователя включить встроенный навигатор (без учёта патча SystemUI). */
    public static boolean navEmbedWanted(Context c) {
        return Prefs.get(c).getBoolean(KEY_NAV_EMBED, true);
    }

    /**
     * Встроенный навигатор реально активен только если пользователь включил его
     * и SystemUI уже пропатчен (ActivityView иначе падает).
     */
    public static boolean navEmbedEnabled(Context c) {
        if (!navEmbedWanted(c)) return false;
        return com.ex2tools.iv.plugin.SystemUiPluginInstaller.isPatched(c);
    }

    public static void setNavEmbedEnabled(Context c, boolean on) {
        Prefs.get(c).edit().putBoolean(KEY_NAV_EMBED, on).apply();
    }

    public static boolean navPackageChosen(Context c) {
        return Prefs.get(c).contains(KEY_NAV_PKG);
    }

    public static String musicPackage(Context c) {
        return Prefs.get(c).getString(KEY_MUSIC_PKG, DEFAULT_MUSIC_PKG);
    }
}

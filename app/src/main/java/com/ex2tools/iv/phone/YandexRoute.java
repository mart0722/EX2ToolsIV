package com.ex2tools.iv.phone;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.home.EmbeddedNavigator;
import com.ex2tools.iv.home.HomeConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Открывает маршрут с телефона в навигаторе ГУ. */
final class YandexRoute {

    private static final Pattern COORD = Pattern.compile(
            "^\\s*(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)\\s*$");

    private YandexRoute() {
    }

    static boolean open(Context context, String url) {
        if (context == null || url == null || url.trim().isEmpty()) return false;
        String raw = url.trim();
        String navi = HomeConfig.navPackage(context);
        if (navi == null || navi.isEmpty()) navi = HomeConfig.DEFAULT_NAV_PKG;
        String deep = toNaviUri(raw);
        if (deep != null && start(context, deep, navi)) {
            LogStore.add(context, "handset route navi " + deep);
            return true;
        }
        if (start(context, raw, navi)) {
            LogStore.add(context, "handset route url " + raw);
            return true;
        }
        if (start(context, raw, null)) {
            LogStore.add(context, "handset route fallback " + raw);
            return true;
        }
        LogStore.add(context, "handset route open failed");
        return false;
    }

    static String toNaviUri(String url) {
        if (url == null) return null;
        String raw = url.trim();
        if (raw.toLowerCase(Locale.US).startsWith("yandexnavi://")) return raw;
        try {
            Uri uri = Uri.parse(raw);
            String rtext = uri.getQueryParameter("rtext");
            if (rtext == null || rtext.isEmpty()) return null;
            List<double[]> points = new ArrayList<>();
            String[] parts = rtext.split("~", -1);
            boolean fromCurrent = parts.length > 0 && parts[0].trim().isEmpty();
            int start = fromCurrent ? 1 : 0;
            for (int i = start; i < parts.length; i++) {
                double[] p = parsePoint(parts[i]);
                if (p == null) return null;
                points.add(p);
            }
            if (points.isEmpty()) return null;
            Uri.Builder b = Uri.parse("yandexnavi://build_route_on_map").buildUpon();
            if (!fromCurrent && points.size() >= 2) {
                double[] from = points.get(0);
                b.appendQueryParameter("lat_from", fmt(from[0]));
                b.appendQueryParameter("lon_from", fmt(from[1]));
            }
            double[] to = points.get(points.size() - 1);
            b.appendQueryParameter("lat_to", fmt(to[0]));
            b.appendQueryParameter("lon_to", fmt(to[1]));
            int viaStart = (!fromCurrent && points.size() >= 2) ? 1 : 0;
            int viaEnd = points.size() - 1;
            int via = 0;
            for (int i = viaStart; i < viaEnd; i++) {
                double[] p = points.get(i);
                b.appendQueryParameter("lat_via_" + via, fmt(p[0]));
                b.appendQueryParameter("lon_via_" + via, fmt(p[1]));
                via++;
            }
            return b.build().toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean start(Context context, String uri, String pkg) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (pkg != null && !pkg.isEmpty()) intent.setPackage(pkg);
            if (intent.resolveActivity(context.getPackageManager()) == null) return false;
            if (HomeConfig.navEmbedEnabled(context) && EmbeddedNavigator.openInSlot(intent)) {
                LogStore.add(context, "handset route kept in nav slot");
                return true;
            }
            context.startActivity(intent);
            return true;
        } catch (Throwable t) {
            LogStore.add(context, "handset route start: " + t);
            return false;
        }
    }

    private static double[] parsePoint(String raw) {
        if (raw == null) return null;
        Matcher m = COORD.matcher(raw);
        if (!m.matches()) return null;
        try {
            return new double[]{
                    Double.parseDouble(m.group(1)),
                    Double.parseDouble(m.group(2))
            };
        } catch (Throwable t) {
            return null;
        }
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.6f", v);
    }
}

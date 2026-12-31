package com.ex2tools.phone;

import android.net.Uri;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Достаёт ссылку маршрута Яндекса из текста «Поделиться». */
final class YandexRoute {

    private static final Pattern URL = Pattern.compile(
            "(?i)((?:https?://(?:www\\.)?yandex\\.(?:ru|com|by|kz|ua)/(?:maps|navi)[^\\s]*)"
                    + "|(?:yandexnavi://[^\\s]+))");

    private YandexRoute() {
    }

    static String extract(String text) {
        if (text == null) return null;
        Matcher m = URL.matcher(text.trim());
        if (!m.find()) return null;
        String url = trimUrl(m.group(1));
        return isRoute(url) ? url : null;
    }

    static String summary(String url) {
        if (url == null) return "";
        try {
            Uri uri = Uri.parse(url);
            String rtext = uri.getQueryParameter("rtext");
            if (rtext == null || rtext.isEmpty()) return url;
            String[] parts = rtext.split("~", -1);
            String from = parts.length == 0 || parts[0].isEmpty()
                    ? "текущее место" : parts[0];
            String to = parts[parts.length - 1];
            if (to == null || to.isEmpty()) return url;
            if (parts.length > 2) {
                return String.format(Locale.US, "%s → … → %s", from, to);
            }
            return from + " → " + to;
        } catch (Throwable t) {
            return url;
        }
    }

    private static boolean isRoute(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.US);
        if (lower.startsWith("yandexnavi://")) {
            return lower.contains("build_route") || lower.contains("rtext=");
        }
        return lower.contains("rtext=");
    }

    private static String trimUrl(String url) {
        if (url == null) return null;
        int end = url.length();
        while (end > 0) {
            char c = url.charAt(end - 1);
            if (c == '.' || c == ',' || c == ';' || c == ')' || c == ']' || c == '"' || c == '\'') {
                end--;
            } else {
                break;
            }
        }
        return url.substring(0, end);
    }
}

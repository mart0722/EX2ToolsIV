package com.ex2tools.iv.voice;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import com.ex2tools.iv.R;
import com.ex2tools.iv.scenarios.Scenario;
import com.ex2tools.iv.scenarios.ScenarioStore;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * tinyasr helpers: context biasing strings and soft-grammar canonicalization of
 * recognized free text against the curated command phrase list.
 */
public final class VoiceGrammar {

    private static final int MAX_TEXT = 2500;
    private static volatile List<String> basePhrases;

    private VoiceGrammar() {
    }

    /** Compact biasing text: [0] title (highest priority), [1] description, [2] caption. */
    public static String[] bias(Context c, String kind) {
        if ("wake".equals(kind)) {
            return new String[]{
                    "Слушай Джили. Слушай, Джили. Слушай Джилли. Слушай Джил.",
                    "слушай джили, слушай джилли",
                    null
            };
        }
        StringBuilder title = new StringBuilder();
        // Key built-in commands (short canonical forms; rare words are picked by tinyasr).
        title.append("слушай джили. добавь виджет. убери виджет. покажи виджет. скрой виджет. ");
        title.append("позвони. набери. запусти сценарий. выключи сценарий. ");
        title.append("включи обогрев руля. выключи обогрев руля. включи обогрев сиденья. выключи обогрев сиденья. ");
        title.append("включи обогрев лобового стекла. включи обогрев заднего стекла. ");
        title.append("поставь температуру. включи вентилятор. направление обдува. рециркуляция. кондиционер. ");
        title.append("открой навигатор. открой музыку. открой радио. закрой приложение. ");
        title.append("громкость. яркость. ночной режим. режим эко. комфорт. спорт. рекуперация. ");
        title.append("открой окна. закрой окна. охлади салон. прогрей салон. открой капот. ");
        // User custom phrases (limit to avoid drowning the 32-phrase tinyasr context budget).
        try {
            int added = 0;
            for (CustomVoiceCommands.Command cmd : CustomVoiceCommands.load(c)) {
                if (!cmd.enabled || added >= 8) continue;
                String p = VoiceText.normalize(cmd.phrase);
                if (p.isEmpty() || p.contains("подогрев") || p.contains("обогрев")) continue;
                title.append(p).append(". ");
                added++;
            }
        } catch (Throwable ignored) {
        }
        // Scenario names (up to 6).
        try {
            int added = 0;
            for (Scenario scenario : ScenarioStore.load(c)) {
                if (added >= 6) break;
                if (scenario.name != null && !scenario.name.trim().isEmpty()) {
                    title.append(scenario.name.trim()).append(". ");
                    added++;
                }
            }
        } catch (Throwable ignored) {
        }
        title.append("слушай джили. ");

        // Description: contacts (important for calls) + app labels.
        StringBuilder description = new StringBuilder();
        try {
            int added = 0;
            for (String name : VoiceCalls.contactNames(c)) {
                if (added >= 60) break;
                description.append(name).append(". ");
                added++;
            }
        } catch (Throwable ignored) {
        }
        try {
            PackageManager pm = c.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
            List<String> seen = new ArrayList<>();
            for (ResolveInfo info : apps) {
                String label = String.valueOf(info.loadLabel(pm));
                if (label.isEmpty()) continue;
                String key = label.toLowerCase(Locale.ROOT);
                if (seen.contains(key)) continue;
                seen.add(key);
                description.append(label).append(". ");
                if (seen.size() >= 60) break;
            }
        } catch (Throwable ignored) {
        }

        // Caption: widget names + misc keywords.
        StringBuilder caption = new StringBuilder();
        for (String label : VoiceWidgets.labels()) caption.append(label).append(". ");

        return new String[]{limit(title), limit(description), limit(caption)};
    }

    private static String limit(StringBuilder sb) {
        String s = sb.toString().trim();
        if (s.length() > MAX_TEXT) s = s.substring(0, MAX_TEXT);
        return s.isEmpty() ? null : s;
    }

    /** Normalized/digitized lines from res/raw/voice_phrases.txt. */
    public static List<String> basePhrases(Context c) {
        List<String> out = basePhrases;
        if (out != null) return out;
        out = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                c.getResources().openRawResource(R.raw.voice_phrases), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String norm = VoiceText.digitize(VoiceText.normalize(line));
                if (!norm.isEmpty()) out.add(norm);
            }
        } catch (Throwable ignored) {
        }
        basePhrases = out;
        return out;
    }

    /**
     * Soft grammar: finds the closest known command phrase for a misrecognized utterance.
     * Returns canonical normalized text or null when nothing is close enough.
     */
    public static String canonical(Context c, String text) {
        String input = VoiceText.digitize(VoiceText.normalize(text));
        if (input.isEmpty()) return null;
        String[] inTok = input.split(" ");
        List<String> candidates = new ArrayList<>(basePhrases(c));
        try {
            for (CustomVoiceCommands.Command cmd : CustomVoiceCommands.load(c)) {
                if (!cmd.enabled) continue;
                String p = VoiceText.digitize(VoiceText.normalize(cmd.phrase));
                if (!p.isEmpty()) candidates.add(p);
                for (String alias : cmd.aliases) {
                    String a = VoiceText.digitize(VoiceText.normalize(alias));
                    if (!a.isEmpty()) candidates.add(a);
                }
            }
        } catch (Throwable ignored) {
        }
        String best = null;
        int bestDist = Integer.MAX_VALUE;
        double bestSim = 0;
        for (String cand : candidates) {
            if (cand.isEmpty() || cand.equals(input)) continue;
            String[] cTok = cand.split(" ");
            if (Math.abs(cTok.length - inTok.length) > 1) continue;
            int dist = wordDistance(inTok, cTok);
            int allowed = cTok.length <= 2 ? 0 : cTok.length <= 4 ? 1 : 2;
            if (dist > allowed) continue;
            double sim = 1.0 - (double) dist / Math.max(cTok.length, inTok.length);
            if (cTok.length <= 2 && sim < 1.0) continue;
            if (cTok.length == 3 && sim < 0.66) continue;
            if (cTok.length == 4 && sim < 0.74) continue;
            if (cTok.length >= 5 && sim < 0.6) continue;
            if (dist < bestDist || (dist == bestDist && sim > bestSim)) {
                best = cand;
                bestDist = dist;
                bestSim = sim;
            }
        }
        return best;
    }

    private static int wordDistance(String[] a, String[] b) {
        int[] prev = new int[b.length + 1];
        int[] cur = new int[b.length + 1];
        for (int j = 0; j <= b.length; j++) prev[j] = j;
        for (int i = 1; i <= a.length; i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length; j++) {
                int cost = tokenEquivalent(a[i - 1], b[j - 1]) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length];
    }

    private static boolean tokenEquivalent(String a, String b) {
        if (a.equals(b)) return true;
        return VoiceWidgets.tokenMatch(a, b);
    }
}

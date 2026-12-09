package com.ex2tools.iv.scenarios;

import android.content.Context;
import android.speech.tts.TextToSpeech;

import com.ex2tools.iv.LogStore;

import java.util.Locale;

/** Озвучивание текста для действия «Сказать». */
public final class ScenarioSpeech {

    private static TextToSpeech tts;
    private static boolean ready;
    private static String pending;
    private static Context appContext;

    private ScenarioSpeech() {
    }

    public static synchronized void speak(Context c, String text) {
        if (text == null || text.trim().isEmpty()) return;
        appContext = c.getApplicationContext();
        if (tts == null) {
            tts = new TextToSpeech(appContext, status -> {
                synchronized (ScenarioSpeech.class) {
                    ready = status == TextToSpeech.SUCCESS;
                    if (ready) {
                        try {
                            tts.setLanguage(new Locale("ru", "RU"));
                        } catch (Throwable ignored) {
                        }
                        if (pending != null) {
                            String queued = pending;
                            pending = null;
                            speakNow(queued);
                        }
                    } else {
                        LogStore.add(appContext, "scenario tts: init failed");
                    }
                }
            });
        }
        if (ready) {
            speakNow(text);
        } else {
            pending = text;
        }
    }

    private static void speakNow(String text) {
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "scenario_tts");
        } catch (Throwable t) {
            LogStore.add(appContext, "scenario tts: speak failed: " + t);
        }
    }
}

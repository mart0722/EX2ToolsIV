package com.ex2tools.iv.phone;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.R;

/**
 * Звук баннера уведомлений с телефона: мягкие премиальные + классические тоны.
 * Файлы: {@code assets/phone_sounds/*.wav}.
 */
public final class PhoneAlertSound {

    public static final String ID_NONE = "none";
    public static final String ID_SILK = "silk";
    public static final String ID_AURA = "aura";
    public static final String ID_NEST = "nest";
    public static final String ID_PEARL = "pearl";
    public static final String ID_WHISPER = "whisper";
    public static final String ID_VELVET = "velvet";
    public static final String ID_CHIME = "chime";
    public static final String ID_PING = "ping";
    public static final String ID_POP = "pop";
    public static final String ID_GLASS = "glass";
    public static final String ID_BELL = "bell";

    public static final String DEFAULT_ID = ID_SILK;

    public static final class Option {
        public final String id;
        public final int labelRes;
        public final int hintRes;
        public final String asset; // null = mute

        Option(String id, int labelRes, int hintRes, String asset) {
            this.id = id;
            this.labelRes = labelRes;
            this.hintRes = hintRes;
            this.asset = asset;
        }
    }

    private static final Option[] OPTIONS = {
            new Option(ID_NONE, R.string.phone_sound_none, R.string.phone_sound_hint_none, null),
            new Option(ID_SILK, R.string.phone_sound_silk, R.string.phone_sound_hint_silk, "phone_sounds/silk.wav"),
            new Option(ID_AURA, R.string.phone_sound_aura, R.string.phone_sound_hint_aura, "phone_sounds/aura.wav"),
            new Option(ID_NEST, R.string.phone_sound_nest, R.string.phone_sound_hint_nest, "phone_sounds/nest.wav"),
            new Option(ID_PEARL, R.string.phone_sound_pearl, R.string.phone_sound_hint_pearl, "phone_sounds/pearl.wav"),
            new Option(ID_WHISPER, R.string.phone_sound_whisper, R.string.phone_sound_hint_whisper, "phone_sounds/whisper.wav"),
            new Option(ID_VELVET, R.string.phone_sound_velvet, R.string.phone_sound_hint_velvet, "phone_sounds/velvet.wav"),
            new Option(ID_CHIME, R.string.phone_sound_chime, R.string.phone_sound_hint_chime, "phone_sounds/chime.wav"),
            new Option(ID_PING, R.string.phone_sound_ping, R.string.phone_sound_hint_ping, "phone_sounds/ping.wav"),
            new Option(ID_POP, R.string.phone_sound_pop, R.string.phone_sound_hint_pop, "phone_sounds/pop.wav"),
            new Option(ID_GLASS, R.string.phone_sound_glass, R.string.phone_sound_hint_glass, "phone_sounds/glass.wav"),
            new Option(ID_BELL, R.string.phone_sound_bell, R.string.phone_sound_hint_bell, "phone_sounds/bell.wav"),
    };

    private static MediaPlayer player;

    private PhoneAlertSound() {
    }

    public static Option[] options() {
        return OPTIONS.clone();
    }

    public static Option find(String id) {
        if (id != null && !id.isEmpty()) {
            for (Option o : OPTIONS) {
                if (o.id.equals(id)) return o;
            }
        }
        for (Option o : OPTIONS) {
            if (o.id.equals(DEFAULT_ID)) return o;
        }
        return OPTIONS[1];
    }

    public static String label(Context context, String id) {
        return context.getString(find(id).labelRes);
    }

    /** Воспроизвести выбранный в prefs звук (при входящем баннере). */
    public static void playSelected(Context context) {
        play(context, Prefs.phoneAlertSound(context));
    }

    public static void play(Context context, String id) {
        Option opt = find(id);
        if (opt.asset == null) return;
        Context app = context.getApplicationContext();
        try {
            stop();
            AssetFileDescriptor afd = app.getAssets().openFd(opt.asset);
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            mp.setOnCompletionListener(p -> {
                try {
                    p.release();
                } catch (Throwable ignored) {
                }
                if (player == p) player = null;
            });
            mp.setOnErrorListener((p, what, extra) -> {
                try {
                    p.release();
                } catch (Throwable ignored) {
                }
                if (player == p) player = null;
                return true;
            });
            mp.prepare();
            player = mp;
            mp.start();
        } catch (Throwable t) {
            LogStore.add(app, "handset sound play failed: " + t);
            stop();
        }
    }

    public static void stop() {
        MediaPlayer mp = player;
        player = null;
        if (mp == null) return;
        try {
            mp.stop();
        } catch (Throwable ignored) {
        }
        try {
            mp.release();
        } catch (Throwable ignored) {
        }
    }
}

package com.ex2tools.iv.home;

import android.content.Context;

/** Описание одной кнопки лаунчера: подпись, иконка, чтение состояния и действие. */
public final class HomeTile {

    /** Ожидание подтверждения от машины (например обогрев руля до режима D). */
    public static final int PENDING = 10;

    /** Читает состояние в фоновом потоке: -1 — неизвестно, 0 — выкл., 1..3 — вкл./уровень, {@link #PENDING} — ждём. */
    public interface Reader {
        int read(Context c);
    }

    /** Выполняется в главном потоке; тяжёлое отправляет через {@link HomeActivity#io}. */
    public interface Action {
        void run(HomeActivity host);
    }

    public enum Accent { BLUE, ORANGE }

    public final String id;
    public final int labelRes;
    public final int iconRes;
    public final Accent accent;
    /** Показывать три точки уровня (подогрев сидений). */
    public final boolean levels;
    final Reader reader;
    final Action action;

    HomeTile(String id, int labelRes, int iconRes, Accent accent, boolean levels,
             Reader reader, Action action) {
        this.id = id;
        this.labelRes = labelRes;
        this.iconRes = iconRes;
        this.accent = accent;
        this.levels = levels;
        this.reader = reader;
        this.action = action;
    }

    public int readState(Context c) {
        try {
            return reader == null ? 0 : reader.read(c);
        } catch (Throwable t) {
            return -1;
        }
    }
}

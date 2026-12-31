package com.ex2tools.iv.ui;

/** Фрагмент, который сам обрабатывает «назад» (например, закрывает вложенный экран). */
public interface BackHandler {
    /** @return true, если нажатие обработано. */
    boolean onBackPressed();
}

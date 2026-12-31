package com.ex2tools.iv.home;

import android.content.Intent;

/** Доступ к встроенному навигатору из других модулей приложения. */
public final class EmbeddedNavigator {

    private EmbeddedNavigator() {
    }

    /** Запускает intent в слоте рабочего стола, если навигатор сейчас встроен. */
    public static boolean openInSlot(Intent intent) {
        NavEmbed embed = NavEmbed.live();
        return embed != null && embed.startInSlot(intent);
    }
}

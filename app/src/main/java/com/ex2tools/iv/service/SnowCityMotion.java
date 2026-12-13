package com.ex2tools.iv.service;

final class SnowCityMotion {
    static float cover(int width, int height, int imageWidth, int imageHeight) {
        return Math.max(width / (float) imageWidth, height / (float) imageHeight);
    }

    private SnowCityMotion() {}

    static float fall(float start, float speed, long elapsedMs) {
        float position = start + speed * elapsedMs / 1000f;
        return position - (float) Math.floor(position);
    }

    static float carX(long elapsedMs) {
        long cycle = Math.floorMod(elapsedMs, 28_000L);
        if (cycle < 8_000 || cycle >= 18_000) return Float.NaN;
        return -0.15f + 1.24f * (cycle - 8_000) / 10_000f;
    }

    static float windowLight(int windowIndex, long elapsedMs) {
        long phase = Math.floorMod(elapsedMs + windowIndex * 4_900L, 32_000L);
        float fade = Math.min(phase - 2_000, 10_000 - phase) / 1_000f;
        return Math.max(0f, Math.min(1f, fade));
    }
}

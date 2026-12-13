package com.ex2tools.iv.service;

import org.junit.Test;
import static org.junit.Assert.*;

public class SnowCityMotionTest {
    @Test public void carCrossesTheStreetOccasionallyAndStaysOffScreenBetweenPasses() {
        assertTrue(Float.isNaN(SnowCityMotion.carX(2_000)));
        assertTrue(SnowCityMotion.carX(8_000) < 0);
        assertTrue(SnowCityMotion.carX(14_000) > SnowCityMotion.carX(10_000));
        assertTrue(Float.isNaN(SnowCityMotion.carX(18_000)));
        assertEquals(SnowCityMotion.carX(10_000), SnowCityMotion.carX(38_000), 0.0001f);
    }

    @Test public void snowFallsAndWrapsIntoTheVisibleArea() {
        assertEquals(0.35f, SnowCityMotion.fall(0.25f, 0.1f, 1_000), 0.0001f);
        assertEquals(0.05f, SnowCityMotion.fall(0.95f, 0.1f, 1_000), 0.0001f);
    }

    @Test public void windowsTurnOnAndOffGraduallyAtDifferentTimes() {
        assertEquals(0f, SnowCityMotion.windowLight(0, 0), 0.0001f);
        assertEquals(0.5f, SnowCityMotion.windowLight(0, 2_500), 0.0001f);
        assertEquals(1f, SnowCityMotion.windowLight(0, 4_000), 0.0001f);
        assertEquals(0.5f, SnowCityMotion.windowLight(0, 9_500), 0.0001f);
        assertEquals(0f, SnowCityMotion.windowLight(0, 11_000), 0.0001f);
        assertEquals(1f, SnowCityMotion.windowLight(1, 0), 0.0001f);
        assertEquals(0f, SnowCityMotion.windowLight(0, 32_000), 0.0001f);
    }

    @Test public void wideAndNarrowWindowsAreCovered() {
        for (int w : new int[]{1280, 1920, 2160}) {
            float scale = SnowCityMotion.cover(w, 960, 1600, 900);
            assertTrue(scale * 1600 >= w && scale * 900 >= 960);
        }
    }
}

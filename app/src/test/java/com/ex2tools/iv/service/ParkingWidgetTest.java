package com.ex2tools.iv.service;

import org.junit.Test;

import static org.junit.Assert.*;

public class ParkingWidgetTest {
    @Test public void flymePromptUsesMenuPositionsAndWallClockEndTime() {
        var now = java.time.LocalTime.of(22, 45);
        assertEquals(1, ParkingFlymeDisplay.index(30));
        assertEquals(2, ParkingFlymeDisplay.index(60));
        assertEquals(3, ParkingFlymeDisplay.index(120));
        assertThrows(IllegalArgumentException.class, () -> ParkingFlymeDisplay.index(90));
        assertEquals("23:15", ParkingFlymeDisplay.end(now, 30, "Завтра"));
        assertEquals("23:45", ParkingFlymeDisplay.end(now, 60, "Завтра"));
        assertEquals("Завтра 00:45", ParkingFlymeDisplay.end(now, 120, "Завтра "));
    }

    @Test public void explicitNinetyMinuteResponseNeverMatchesAWidgetButton() {
        for (int minutes : new int[]{30, 60, 120}) {
            assertFalse(ParkingClimateWidget.runningMode(0x201B0105, minutes));
            assertTrue(ParkingClimateWidget.runningMode(ParkingClimateWidget.modeForMinutes(minutes), minutes));
            assertTrue(ParkingClimateWidget.runningMode(0x201B0114, minutes));
        }
    }

    @Test public void usesFlymeMenuValues() {
        assertEquals(0x201B0102, ParkingClimateWidget.modeForMinutes(30));
        assertEquals(0x201B0104, ParkingClimateWidget.modeForMinutes(60));
        assertEquals(0x201B0106, ParkingClimateWidget.modeForMinutes(120));
        assertThrows(IllegalArgumentException.class, () -> ParkingClimateWidget.modeForMinutes(90));
    }

    @Test public void missingGearDoesNotEndMonitoring() {
        assertFalse(ParkingClimateWidget.leftPark(Integer.MIN_VALUE));
        assertFalse(ParkingClimateWidget.leftPark(0));
        assertFalse(ParkingClimateWidget.leftPark(4));
        assertTrue(ParkingClimateWidget.leftPark(8));
    }
}

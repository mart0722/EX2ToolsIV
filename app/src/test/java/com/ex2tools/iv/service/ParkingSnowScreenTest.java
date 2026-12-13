package com.ex2tools.iv.service;

import org.junit.Test;
import static org.junit.Assert.*;

public class ParkingSnowScreenTest {
    @Test public void closesAtSelectedDeadlineEvenIfVehicleStillReportsCountdown() {
        for (int minutes : new int[]{30, 60, 120}) {
            long start = 123456;
            long deadline = start + minutes * 60_000L;
            int[] hides = {0};
            SnowScreenDeadline screen = new SnowScreenDeadline(start, minutes, () -> hides[0]++);
            assertEquals(minutes * 60_000L - 4000, screen.remaining(start + 4000));
            screen.check(deadline - 1);
            assertEquals(0, hides[0]);
            screen.check(deadline);
            assertEquals(1, hides[0]);
            screen.check(deadline + 60_000);
            assertEquals(1, hides[0]);
        }
    }

    @Test public void closesAfterSleepAndEarlyExitIsFinal() {
        int[] hides = {0};
        SnowScreenDeadline screen = new SnowScreenDeadline(0, 30, () -> hides[0]++);
        screen.check(1_801_000);
        assertEquals(1, hides[0]);
        SnowScreenDeadline next = new SnowScreenDeadline(0, 30, () -> hides[0]++);
        next.close();
        assertEquals(2, hides[0]);
        next.check(1_800_000);
        assertEquals(2, hides[0]);
    }

    @Test public void onlyConfirmedParkingTimersCanShowSnow() {
        for (int minutes : new int[]{30, 60, 120}) {
            int mode = ParkingClimateWidget.modeForMinutes(minutes);
            assertTrue(ParkingClimateWidget.allowSnow(true, true, 4, mode, minutes));
            assertTrue(ParkingClimateWidget.allowSnow(true, true, 4, 0x201B0114, minutes));
            assertFalse(ParkingClimateWidget.allowSnow(false, true, 4, mode, minutes));
            assertFalse(ParkingClimateWidget.allowSnow(true, false, 4, mode, minutes));
            assertFalse(ParkingClimateWidget.allowSnow(true, true, 8, mode, minutes));
            assertFalse(ParkingClimateWidget.allowSnow(true, true, 0, mode, minutes));
            assertFalse(ParkingClimateWidget.allowSnow(true, true, 4, null, minutes));
            assertFalse(ParkingClimateWidget.allowSnow(true, true, 4, 0, minutes));
        }
    }
}

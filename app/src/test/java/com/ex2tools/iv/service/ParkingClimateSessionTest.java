package com.ex2tools.iv.service;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class ParkingClimateSessionTest {
    @Test public void replacesOnlyAfterConfirmedStop() {
        FakeTimer timer = new FakeTimer();
        ParkingClimateSession session = new ParkingClimateSession();
        assertTrue(session.select(timer, 30));
        assertTrue(session.select(timer, 60));
        assertTrue(session.select(timer, 120));
        assertEquals(List.of("start 30", "stop", "start 60", "stop", "start 120"), timer.commands);
        assertEquals(120, session.activeMinutes());
    }

    @Test public void keepsOldSessionIfStopFailsOrDurationIsUnavailable() {
        FakeTimer timer = new FakeTimer();
        ParkingClimateSession session = new ParkingClimateSession();
        assertTrue(session.select(timer, 30));
        timer.stopWorks = false;
        assertFalse(session.select(timer, 60));
        timer.supported = false;
        assertFalse(session.select(timer, 120));
        assertEquals(List.of("start 30", "stop"), timer.commands);
        assertEquals(30, session.activeMinutes());
    }

    @Test public void clearsSelectionIfRestartFails() {
        FakeTimer timer = new FakeTimer();
        ParkingClimateSession session = new ParkingClimateSession();
        assertTrue(session.select(timer, 30));
        timer.startWorks = false;
        assertFalse(session.select(timer, 120));
        assertEquals(0, session.activeMinutes());
    }

    @Test public void tappingActiveDurationStopsWithoutRestarting() {
        FakeTimer timer = new FakeTimer();
        ParkingClimateSession session = new ParkingClimateSession();
        assertTrue(session.select(timer, 120));
        assertTrue(session.select(timer, 120));
        assertEquals(0, session.activeMinutes());
        assertEquals(List.of("start 120", "stop"), timer.commands);
    }

    @Test public void failedCancellationKeepsActiveDuration() {
        FakeTimer timer = new FakeTimer();
        ParkingClimateSession session = new ParkingClimateSession();
        assertTrue(session.select(timer, 30));
        timer.stopWorks = false;
        assertFalse(session.select(timer, 30));
        assertEquals(30, session.activeMinutes());
        assertEquals(List.of("start 30", "stop"), timer.commands);
    }

    @Test public void explicitStopRequiresConfirmedActiveDurationAndNoPendingCommand() {
        assertFalse(ParkingClimateWidget.showStop(0, 0));
        assertFalse(ParkingClimateWidget.showStop(0, 60));
        assertTrue(ParkingClimateWidget.showStop(60, 0));
        assertFalse(ParkingClimateWidget.showStop(60, 60));
        assertFalse(ParkingClimateWidget.showStop(60, 120));
        FakeTimer timer = new FakeTimer();
        ParkingClimateSession session = new ParkingClimateSession();
        assertTrue(session.select(timer, 60));
        assertTrue(session.select(timer, 120));
        assertTrue(session.stop(timer));
        assertEquals(0, session.activeMinutes());
        assertEquals(List.of("start 60", "stop", "start 120", "stop"), timer.commands);
    }

    @Test public void repeatedStopIsIdempotent() {
        FakeTimer timer = new FakeTimer();
        ParkingClimateSession session = new ParkingClimateSession();
        assertTrue(session.select(timer, 120));
        assertTrue(session.stop(timer));
        assertTrue(session.stop(timer));
        assertEquals(List.of("start 120", "stop"), timer.commands);
    }

    @Test public void neverReplacesAnUnownedTimer() {
        FakeTimer timer = new FakeTimer();
        timer.off = false;
        assertFalse(new ParkingClimateSession().select(timer, 60));
        assertTrue(timer.commands.isEmpty());
    }

    private static final class FakeTimer implements ParkingClimateSession.Timer {
        final List<String> commands = new ArrayList<>();
        boolean supported = true;
        boolean off = true;
        boolean stopWorks = true;
        boolean startWorks = true;

        @Override public boolean prepare(int minutes) { return supported; }
        @Override public boolean isOff() { return off; }
        @Override public boolean start(int minutes) {
            commands.add("start " + minutes);
            if (startWorks) off = false;
            return startWorks;
        }
        @Override public boolean stop() {
            commands.add("stop");
            if (stopWorks) off = true;
            return stopWorks;
        }
    }
}

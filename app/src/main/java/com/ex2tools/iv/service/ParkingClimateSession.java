package com.ex2tools.iv.service;

final class ParkingClimateSession {
    interface Timer {
        boolean prepare(int minutes);
        boolean isOff();
        boolean start(int minutes);
        boolean stop();
    }

    private volatile int activeMinutes;

    int activeMinutes() {
        return activeMinutes;
    }

    void clear() {
        activeMinutes = 0;
    }

    boolean select(Timer timer, int minutes) {
        if (activeMinutes == minutes) return stop(timer);
        if (timer.isOff()) clear();
        if (!timer.prepare(minutes)) return false;
        if (activeMinutes != 0 && !stop(timer)) return false;
        if (!timer.isOff() || !timer.start(minutes)) return false;
        activeMinutes = minutes;
        return true;
    }

    boolean stop(Timer timer) {
        if (activeMinutes == 0) return true;
        if (!timer.isOff() && !timer.stop()) return false;
        clear();
        return true;
    }
}

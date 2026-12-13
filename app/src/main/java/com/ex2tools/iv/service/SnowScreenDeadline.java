package com.ex2tools.iv.service;

import java.util.concurrent.TimeUnit;

final class SnowScreenDeadline {
    private final long end;
    private final Runnable dismiss;
    private boolean closed;

    SnowScreenDeadline(long commandAt, int minutes, Runnable dismiss) {
        this.end = commandAt + TimeUnit.MINUTES.toMillis(minutes);
        this.dismiss = dismiss;
    }

    long remaining(long now) {
        return Math.max(0, end - now);
    }

    void check(long now) {
        if (now >= end) close();
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        dismiss.run();
    }
}

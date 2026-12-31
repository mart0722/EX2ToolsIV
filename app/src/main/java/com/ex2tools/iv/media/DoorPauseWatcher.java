package com.ex2tools.iv.media;

import android.content.Context;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.state.VehicleState;

/**
 * Открыли дверь водителя — играющий плеер ставится на паузу.
 * Состояние двери берём из DOOR_POS (зона 1): по данным Sapo 1 = открыта, 2 = закрыта.
 */
public final class DoorPauseWatcher {
    private static final int DRIVER_DOOR_AREA = 1;
    private static final int DOOR_OPEN = 1;
    private static final long POLL_MS = 500L;

    private final Context context;
    private volatile boolean running;
    private Thread worker;

    public DoorPauseWatcher(Context c) {
        context = c.getApplicationContext();
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::loop, "door-pause-watch");
        worker.setDaemon(true);
        worker.start();
        LogStore.add(context, "door pause: started");
    }

    public synchronized void stop() {
        if (!running) return;
        running = false;
        if (worker != null) worker.interrupt();
        worker = null;
        LogStore.add(context, "door pause: stopped");
    }

    private void loop() {
        VehicleState state = null;
        Boolean wasOpen = null;
        Integer lastRaw = null;
        boolean subscribed = false;
        try {
            state = VehicleState.get();
            while (running) {
                if (!state.ensure(context)) {
                    Thread.sleep(3000L);
                    continue;
                }
                if (!subscribed) {
                    state.subscribe(CarProps.DOOR_POS, new int[]{DRIVER_DOOR_AREA});
                    subscribed = true;
                }
                Object raw = state.value(CarProps.DOOR_POS, DRIVER_DOOR_AREA, 1500L);
                if (raw instanceof Number) {
                    int v = ((Number) raw).intValue();
                    if (lastRaw == null || lastRaw != v) {
                        LogStore.add(context, "door pause: driver door raw=" + v);
                        lastRaw = v;
                    }
                    boolean open = v == DOOR_OPEN;
                    if (wasOpen != null && !wasOpen && open) {
                        boolean paused = PlayerControl.pausePlaying(context);
                        LogStore.add(context, "door pause: driver door opened, paused=" + paused);
                    }
                    wasOpen = open;
                }
                Thread.sleep(POLL_MS);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            LogStore.add(context, "door pause: " + t);
        } finally {
            if (subscribed && state != null) {
                try { state.unsubscribe(CarProps.DOOR_POS, new int[]{DRIVER_DOOR_AREA}); } catch (Throwable ignored) { }
            }
        }
    }
}

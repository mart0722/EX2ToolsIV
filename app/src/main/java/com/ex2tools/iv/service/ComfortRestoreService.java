package com.ex2tools.iv.service;

import android.app.NotificationManager;
import android.app.Service;
import android.car.hardware.CarPropertyValue;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.climate.ClimateController;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.state.VehicleState;
import com.ex2tools.iv.vehicle.CommandDispatcher;
import com.ex2tools.iv.vehicle.VhalGateway;
import com.ex2tools.iv.widgets.WidgetsCommon;

import java.util.concurrent.atomic.AtomicBoolean;

/** Восстанавливает обогрев руля и сидений после загрузки/пробуждения. */
public final class ComfortRestoreService extends Service {

    private static final long POLL_MS = 1500L;
    private static final long RETRY_MS = 5000L;
    private static final long RESTORE_MS = 30_000L;

    private final AtomicBoolean wakeRequested = new AtomicBoolean(true);
    private Thread worker;
    private boolean wakeReceiverRegistered;

    private final BroadcastReceiver wakeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            wakeRequested.set(true);
        }
    };

    public static void sync(Context c) {
        if (enabled(c)) startIfEnabled(c);
        else stop(c);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, ComfortRestoreService.class));
    }

    private static boolean enabled(Context c) {
        return Prefs.comfortRestore(c) && !ServiceModeManager.isActive(c);
    }

    public static void startIfEnabled(Context c) {
        if (!enabled(c)) return;
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, ComfortRestoreService.class));
        } catch (Throwable t) {
            LogStore.add(c, "comfort restore start failed: " + t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NotificationHelper.ID_COMFORT,
                NotificationHelper.comfort(this));
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            ContextCompat.registerReceiver(this, wakeReceiver, filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            wakeReceiverRegistered = true;
        } catch (RuntimeException e) {
            LogStore.add(this, "comfort restore wake receiver failed: " + e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!enabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker != null) return START_STICKY;
        worker = new Thread(this::runRestore, "ex2-comfort");
        worker.start();
        return START_STICKY;
    }

    private void runRestore() {
        try {
            VehicleState state = VehicleState.get();
            boolean ignitionWasOff = false;
            RestoreCycle cycle = null;
            while (!Thread.currentThread().isInterrupted() && enabled(this)) {
                if (state.ensure(this)) {
                    Boolean ignitionOn = Telemetry.ignitionOn();
                    boolean ignitionOff = Boolean.FALSE.equals(ignitionOn);
                    boolean woke = wakeRequested.getAndSet(false);
                    if (woke || (ignitionWasOff && !ignitionOff)) {
                        cycle = new RestoreCycle();
                        LogStore.add(this, "comfort restore: wake");
                    }
                    ignitionWasOff = ignitionOff;
                    if (cycle != null && cycle.advance(state)) cycle = null;
                }
                Thread.sleep(POLL_MS);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            LogStore.add(this, "comfort restore error: " + t);
        } finally {
            stopSelf();
        }
    }

    private final class RestoreCycle {
        private int wheel = Prefs.savedWheelHeat(ComfortRestoreService.this);
        private int driver = Prefs.savedSeatHeat(ComfortRestoreService.this, 1);
        private int passenger = Prefs.savedSeatHeat(ComfortRestoreService.this, 4);
        private long nextAttempt = SystemClock.elapsedRealtime() + POLL_MS;
        private final long seatDeadline = nextAttempt + RESTORE_MS;
        private long wheelDeadline;
        private boolean wheelRequested;

        private boolean advance(VehicleState state) {
            long now = SystemClock.elapsedRealtime();
            if (now < nextAttempt) return false;
            nextAttempt = now + RETRY_MS;

            Context c = ComfortRestoreService.this;
            // Serialize restoration with widget actions that update the saved levels.
            synchronized (WidgetsCommon.class) {
                if (Thread.currentThread().isInterrupted() || !enabled(c)) return true;
                if (wheel != Prefs.savedWheelHeat(c)) wheel = 0;
                if (driver != Prefs.savedSeatHeat(c, 1)) driver = 0;
                if (passenger != Prefs.savedSeatHeat(c, 4)) passenger = 0;

                if (wheel > 0) wheel = restoreWheel(state, now);
                if (driver > 0) driver = restoreSeat(1, driver, now);
                if (passenger > 0) passenger = restoreSeat(4, passenger, now);
            }
            return wheel == 0 && driver == 0 && passenger == 0;
        }

        private int restoreWheel(VehicleState state, long now) {
            for (int area : state.areas(CarProps.STEERING_WHEEL_HEAT, CarProps.WHEEL_HEAT_AREAS)) {
                Object value = readAvailable(CarProps.STEERING_WHEEL_HEAT, area);
                if (Boolean.TRUE.equals(value) || (value instanceof Number n && n.intValue() > 0)) {
                    LogStore.add(ComfortRestoreService.this, "comfort restore: wheel confirmed");
                    return 0;
                }
            }
            if (wheelDeadline != 0L && now >= wheelDeadline) return timedOut("wheel");
            if (Telemetry.gear(ComfortRestoreService.this) == CarProps.GEAR_DRIVE) {
                if (wheelDeadline == 0L) wheelDeadline = now + RESTORE_MS;
            } else if (wheelRequested) {
                return wheel;
            }
            wheelRequested = true;
            return sent("wheel", wheel, ClimateController.get().setWheelHeatLevel(wheel));
        }

        private int restoreSeat(int area, int level, long now) {
            String name = "seat" + area;
            Object value = readAvailable(CarProps.SEAT_HEAT, area);
            if (Integer.valueOf(level).equals(value)) {
                LogStore.add(ComfortRestoreService.this, "comfort restore: " + name + " confirmed");
                return 0;
            }
            if (now >= seatDeadline) return timedOut(name);
            return sent(name, level, ClimateController.get().setSeatHeat(area, level));
        }

        private int timedOut(String name) {
            LogStore.add(ComfortRestoreService.this, "comfort restore: " + name + " not confirmed");
            return 0;
        }

        private int sent(String name, int level, CommandDispatcher.Result result) {
            LogStore.add(ComfortRestoreService.this, "comfort restore: " + name + "="
                    + level + " " + result.status);
            return level;
        }
    }

    private static Object readAvailable(int id, int area) {
        CarPropertyValue<?> value = VhalGateway.get().readValue(id, area);
        return value != null && value.getStatus() == CarPropertyValue.STATUS_AVAILABLE
                ? value.getValue() : null;
    }

    @Override
    public void onDestroy() {
        if (worker != null) worker.interrupt();
        if (wakeReceiverRegistered) unregisterReceiver(wakeReceiver);
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NotificationHelper.ID_COMFORT);
        } catch (Throwable ignored) {
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

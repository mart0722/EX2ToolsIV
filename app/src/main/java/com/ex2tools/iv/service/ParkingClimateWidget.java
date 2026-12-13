package com.ex2tools.iv.service;

import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.vehicle.VhalGateway;
import com.ex2tools.iv.widgets.OverlayWidgetService;
import com.ex2tools.iv.widgets.WidgetsCommon;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static com.ex2tools.iv.service.ParkingClimateTimer.*;

public final class ParkingClimateWidget {
    private static final ParkingClimateSession SESSION = new ParkingClimateSession();
    private static final ScheduledThreadPoolExecutor WORKER = new ScheduledThreadPoolExecutor(1);
    private static final AtomicBoolean STARTING = new AtomicBoolean();
    private static volatile int pendingMinutes;
    private static Monitor monitor;

    private ParkingClimateWidget() {}

    public static int activeMinutes() {
        return SESSION.activeMinutes();
    }

    public static int pendingMinutes() {
        return pendingMinutes;
    }

    static boolean leftPark(int gear) {
        return gear != Integer.MIN_VALUE && gear != 0 && gear != CarProps.GEAR_PARK;
    }

    // COUNTDOWN proves activity only. Flyme may no longer report the selected interval.
    static boolean runningMode(Integer mode, int minutes) {
        return mode != null && (mode == MODE_COUNTDOWN || mode == modeForMinutes(minutes));
    }

    static int modeForMinutes(int minutes) {
        return switch (minutes) {
            case 30 -> MODE_THIRTY_MINUTES;
            case 60 -> MODE_SIXTY_MINUTES;
            case 120 -> MODE_TWO_HOURS;
            default -> throw new IllegalArgumentException("Invalid parking duration " + minutes);
        };
    }

    static boolean allowSnow(boolean preference, boolean widgetEnabled, int gear, Integer mode, int minutes) {
        return preference && widgetEnabled && gear == CarProps.GEAR_PARK && runningMode(mode, minutes);
    }

    public static boolean showStop(int active, int pending) {
        return active > 0 && pending == 0;
    }

    public static void stop(Context context) {
        int active = activeMinutes();
        if (showStop(active, pendingMinutes)) request(context, active, true);
    }

    public static void select(Context context, int minutes) {
        request(context, minutes, false);
    }

    private static void request(Context context, int minutes, boolean stopOnly) {
        Context app = context.getApplicationContext();
        if (!enabled(app) || !STARTING.compareAndSet(false, true)) return;
        boolean cancelling = stopOnly || activeMinutes() == minutes;
        int failureMessage = cancelling ? R.string.parking_widget_stop_failed
                : R.string.parking_widget_unavailable;
        pendingMinutes = minutes;
        OverlayWidgetService.requestUpdate(app);
        WORKER.execute(() -> {
            try {
                if (!enabled(app)) return;
                if (!parked(app)) {
                    showMessage(app, R.string.parking_widget_requires_park);
                    return;
                }
                VhalGateway gateway = VhalGateway.get();
                if (!gateway.ensure(app)) throw new IllegalStateException("Vehicle service unavailable");
                VehicleTimer timer = new VehicleTimer(app, gateway);
                int previous = activeMinutes();
                Integer mode = timer.property.readMode(gateway);
                if (mode == null) throw new IllegalStateException("Parking timer state unavailable");
                if (monitor != null && !timer.matches(mode, previous)) clear(app);
                boolean selected = cancelling ? SESSION.stop(timer) : SESSION.select(timer, minutes);
                if (activeMinutes() == 0) closeMonitor();
                if (selected && activeMinutes() != 0 && (monitor == null || previous != activeMinutes())) {
                    closeMonitor();
                    monitor = new Monitor(timer, minutes);
                    monitor.subscribe();
                }
                if (!selected) showMessage(app, failureMessage);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                LogStore.add(app, "Parking widget: " + failure);
                showMessage(app, failureMessage);
            } finally {
                pendingMinutes = 0;
                STARTING.set(false);
                OverlayWidgetService.requestUpdate(app);
            }
        });
    }

    private static boolean enabled(Context app) {
        return Prefs.overlayEnabled(app, WidgetsCommon.SIZE_PARKING);
    }

    private static boolean parked(Context app) {
        return Telemetry.gear(app) == CarProps.GEAR_PARK;
    }

    private static void showMessage(Context app, int message) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(app, message, Toast.LENGTH_SHORT).show());
    }

    private static void clear(Context app) {
        SESSION.clear();
        closeMonitor();
        OverlayWidgetService.requestUpdate(app);
    }

    private static void closeMonitor() {
        if (monitor == null) return;
        Monitor previous = monitor;
        monitor = null;
        previous.close();
    }

    private static final class VehicleTimer implements ParkingClimateSession.Timer {
        final Context app;
        final VhalGateway gateway;
        final TimerProperty property;
        private int encoded;
        private long commandAt;

        VehicleTimer(Context app, VhalGateway gateway) throws ReflectiveOperationException {
            this.app = app;
            this.gateway = gateway;
            property = TimerProperty.resolve(app);
        }

        @Override public boolean prepare(int minutes) {
            try {
                encoded = property.encode(modeForMinutes(minutes));
                return true;
            } catch (ReflectiveOperationException | RuntimeException failure) {
                LogStore.add(app, "Parking widget: " + minutes + " minutes unavailable: " + failure);
                return false;
            }
        }

        @Override public boolean isOff() {
            return Integer.valueOf(MODE_OFF).equals(property.readMode(gateway));
        }

        boolean matches(int minutes) {
            return matches(property.readMode(gateway), minutes);
        }

        boolean matches(Integer mode, int minutes) {
            return runningMode(mode, minutes);
        }

        @Override public boolean start(int minutes) {
            if (!enabled(app) || !parked(app) || !isOff()) return false;
            java.time.LocalTime start = java.time.LocalTime.now();
            commandAt = SystemClock.elapsedRealtime();
            if (!gateway.writeInt(property.id, GLOBAL_AREA, encoded) || !await(() -> matches(minutes))) {
                return false;
            }
            if (!ParkingFlymeDisplay.sync(app, start, minutes)) {
                showMessage(app, R.string.parking_widget_display_failed);
            }
            return true;
        }

        @Override public boolean stop() {
            return enabled(app) && parked(app) && matches(activeMinutes())
                    && gateway.writeInt(property.id, GLOBAL_AREA, property.stopValue)
                    && await(this::isOff);
        }

        private boolean await(BooleanSupplier confirmed) {
            long deadline = SystemClock.elapsedRealtime() + 4000;
            SystemClock.sleep(800);
            do {
                SystemClock.sleep(200);
                if (confirmed.getAsBoolean()) return true;
            } while (SystemClock.elapsedRealtime() < deadline);
            return false;
        }
    }

    private static final class Monitor implements CarPropertyManager.CarPropertyEventCallback {
        private final VehicleTimer timer;
        private final int minutes;
        private final long startedAt = SystemClock.elapsedRealtimeNanos();
        private final long expiresAt;
        private CarPropertyManager properties;
        private ScheduledFuture<?> poll;
        private ParkingSnowCityOverlay snow;
        private boolean firstCheck = true;

        Monitor(VehicleTimer timer, int minutes) {
            this.timer = timer;
            this.minutes = minutes;
            expiresAt = startedAt + TimeUnit.MINUTES.toNanos(minutes + 1L);
        }

        void subscribe() {
            poll = WORKER.scheduleWithFixedDelay(this::check, 0, 1, TimeUnit.SECONDS);
            CarPropertyManager manager = timer.gateway.cpm();
            try {
                if (manager.registerCallback(this, timer.property.id, 0f)) {
                    properties = manager;
                }
            } catch (RuntimeException failure) {
                LogStore.add(timer.app, "Parking widget: timer subscription unavailable: " + failure);
            }
        }

        @Override public void onChangeEvent(CarPropertyValue event) {
            if (event.getStatus() != CarPropertyValue.STATUS_AVAILABLE
                    || !(event.getValue() instanceof Number value)) return;
            long timestamp = event.getTimestamp();
            if (event.getPropertyId() == timer.property.id && event.getAreaId() == GLOBAL_AREA
                    && timestamp > startedAt) {
                Integer mode = timer.property.decode(value.intValue());
                WORKER.execute(() -> {
                    if (monitor == this && mode != null && !timer.matches(mode, minutes)) clear(timer.app);
                });
            }
        }

        @Override public void onErrorEvent(int id, int area) {}

        void check() {
            if (monitor != this) return;
            try {
                int gear = Telemetry.gear(timer.app);
                if (SystemClock.elapsedRealtimeNanos() >= expiresAt || leftPark(gear)) {
                    clear(timer.app);
                    return;
                }
                Integer mode = timer.property.readMode(timer.gateway);
                if (mode != null && !timer.matches(mode, minutes)) {
                    clear(timer.app);
                    return;
                }
                if (allowSnow(Prefs.parkingWidgetSnow(timer.app), enabled(timer.app), gear, mode, minutes)
                        && !com.ex2tools.iv.servicemode.ServiceModeManager.isActive(timer.app)) {
                    if (firstCheck) {
                        snow = new ParkingSnowCityOverlay(timer.app, timer.commandAt, minutes);
                        snow.show(() -> ParkingClimateWidget.stop(timer.app));
                    }
                    if (snow != null) snow.updateInfo();
                } else {
                    hideSnow();
                }
                firstCheck = false;
            } catch (RuntimeException failure) {
                hideSnow();
                LogStore.add(timer.app, "Parking widget: timer monitoring failed: " + failure);
            }
        }

        private void hideSnow() {
            if (snow != null) snow.hide();
            snow = null;
        }

        void close() {
            hideSnow();
            if (poll != null) poll.cancel(false);
            if (properties != null) {
                try {
                    properties.unregisterCallback(this);
                } catch (RuntimeException ignored) {
                    // Late callbacks are rejected by the monitor identity check.
                }
            }
        }
    }
}

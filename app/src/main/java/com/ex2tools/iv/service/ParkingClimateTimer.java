package com.ex2tools.iv.service;

import android.car.hardware.CarPropertyValue;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Process;

import com.ex2tools.iv.vehicle.VhalGateway;

import java.lang.reflect.Method;

final class ParkingClimateTimer {
    private static final String SETTINGS_PACKAGE = "com.flyme.auto.settings";
    private static final String ADAPT_CAR = "com.ecarx.xui.adaptapi.car.Car";
    private static final int SETTINGS_FUNCTION = 2;
    private static final int PCM_TIMER_FUNCTION = 0x201B0100;
    static final int GLOBAL_AREA = 0;
    static final int MODE_OFF = 0;
    static final int MODE_THIRTY_MINUTES = 0x201B0102;
    static final int MODE_SIXTY_MINUTES = 0x201B0104;
    static final int MODE_TWO_HOURS = 0x201B0106;
    static final int MODE_COUNTDOWN = 0x201B0114;

    private ParkingClimateTimer() {}

    private static Integer availableInt(CarPropertyValue<?> property) {
        if (property == null || property.getStatus() != CarPropertyValue.STATUS_AVAILABLE) return null;
        return property.getValue() instanceof Number value ? value.intValue() : null;
    }

    static final class TimerProperty {
        final int id;
        final int stopValue;
        private final Object mapping;
        private final Method decode;

        private TimerProperty(int id, int stopValue, Object mapping, Method decode) {
            this.id = id;
            this.stopValue = stopValue;
            this.mapping = mapping;
            this.decode = decode;
        }

        static TimerProperty resolve(Context context) throws ReflectiveOperationException {
            Class<?> carApi = carApi(context);
            ClassLoader loader = carApi.getClassLoader();
            String base = "com.ecarx.xui.adaptapi.car.IWrapper";
            Class<?> wrapperApi = Class.forName(base, false, loader);
            Class<?> mappingApi = Class.forName(base + "$IPropertyId", false, loader);
            Object wrapper = carApi.getMethod("createWrapper", Context.class).invoke(null, context);
            if (wrapper == null) throw new IllegalStateException("Flyme wrapper unavailable");
            Object mapping = wrapperApi.getMethod("getWrappedPropertyId", int.class, int.class)
                    .invoke(wrapper, SETTINGS_FUNCTION, PCM_TIMER_FUNCTION);
            if (mapping == null) throw new IllegalStateException("Flyme timer mapping unavailable");
            int id = (int) mappingApi.getMethod("getPropertyId").invoke(mapping);
            Integer stopValue = (Integer) mappingApi.getMethod("getPropertyValue", int.class)
                    .invoke(mapping, MODE_OFF);
            if (id <= 0 || stopValue == null) {
                throw new IllegalStateException("Flyme timer property or stop value missing");
            }
            Method decode = mappingApi.getMethod("getPropertyAdaptValue", int.class);
            return new TimerProperty(id, stopValue, mapping, decode);
        }

        int encode(int mode) throws ReflectiveOperationException {
            Class<?> api = decode.getDeclaringClass();
            Integer raw = (Integer) api.getMethod("getPropertyValue", int.class)
                    .invoke(mapping, mode);
            if (raw == null || raw == stopValue
                    || !Integer.valueOf(mode).equals(decode(raw))) {
                throw new IllegalStateException("Parking timer mapping unavailable");
            }
            return raw;
        }

        Integer readMode(VhalGateway gateway) {
            return decode(availableInt(gateway.readValue(id, GLOBAL_AREA)));
        }

        private static Class<?> carApi(Context context) throws ReflectiveOperationException {
            try {
                return Class.forName(ADAPT_CAR);
            } catch (ClassNotFoundException unavailable) {
                try {
                    Context settings = context.createPackageContext(SETTINGS_PACKAGE,
                            Context.CONTEXT_INCLUDE_CODE);
                    ApplicationInfo info = settings.getApplicationInfo();
                    if ((info.flags & ApplicationInfo.FLAG_SYSTEM) == 0 || info.uid != Process.myUid()) {
                        throw new SecurityException("Flyme Settings is not a system app with the same UID");
                    }
                    return Class.forName(ADAPT_CAR, false, settings.getClassLoader());
                } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
                    throw new ClassNotFoundException(ADAPT_CAR, missing);
                }
            }
        }

        Integer decode(Integer raw) {
            if (raw == null) return null;
            try {
                return (Integer) decode.invoke(mapping, raw);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }
    }
}

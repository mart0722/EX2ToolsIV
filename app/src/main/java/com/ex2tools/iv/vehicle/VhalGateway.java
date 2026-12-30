package com.ex2tools.iv.vehicle;

import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;
import android.util.Log;

import com.ex2tools.iv.LogStore;

/** Единственная точка чтения VHAL. Записи здесь нет по построению. */
public final class VhalGateway {

    private static volatile VhalGateway instance;

    private Car car;
    private volatile CarPropertyManager cpm;
    private Context appContext;
    private CapabilityRegistry capabilities;

    public static VhalGateway get() {
        VhalGateway local = instance;
        if (local == null) {
            synchronized (VhalGateway.class) {
                local = instance;
                if (local == null) {
                    local = new VhalGateway();
                    instance = local;
                }
            }
        }
        return local;
    }

    public synchronized boolean ensure(Context context) {
        if (appContext == null) {
            appContext = context.getApplicationContext();
        }
        if (car != null) {
            boolean connected = false;
            try {
                connected = car.isConnected();
            } catch (Throwable ignored) {
            }
            if (!connected) {
                LogStore.add(appContext, "VhalGateway: car disconnected, reconnecting");
                closeLocked();
            } else if (cpm != null) {
                return true;
            }
        }
        try {
            if (car == null) {
                car = Car.createCar(appContext);
            }
            if (car == null) return false;
            Object manager = car.getCarManager("property");
            if (manager instanceof CarPropertyManager) {
                cpm = (CarPropertyManager) manager;
                capabilities = new CapabilityRegistry(cpm);
                LogStore.add(appContext, "VhalGateway connected: "
                        + capabilities.count() + " properties");
                return true;
            }
            LogStore.add(appContext, "VhalGateway: property manager unavailable");
            closeLocked();
        } catch (Throwable t) {
            LogStore.add(appContext, "VhalGateway connect failed: " + t);
            closeLocked();
        }
        return false;
    }

    public CarPropertyManager cpm() {
        return cpm;
    }

    public CapabilityRegistry capabilities() {
        return capabilities;
    }

    public Context appContext() {
        return appContext;
    }

    public boolean isConnected() {
        return cpm != null;
    }

    public boolean writeInt(int id, int area, int value) {
        try {
            if (cpm == null) return false;
            cpm.setIntProperty(id, area, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean writeFloat(int id, int area, float value) {
        try {
            if (cpm == null) return false;
            cpm.setFloatProperty(id, area, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean writeBool(int id, int area, boolean value) {
        try {
            if (cpm == null) return false;
            cpm.setBooleanProperty(id, area, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Сырая INT-запись через ICarProperty в обход вендорской адаптации
     * CarPropertyManager. Нужна для рециркуляции: адаптация NativeModule
     * (convertFunctionValueToPropValue) для 354419976 возвращает 1 при любом
     * значении, поэтому обычный setIntProperty(..., 0) включает рециркуляцию
     * вместо выключения.
     */
    public boolean writeRawInt(int id, int area, int value) {
        if (cpm == null) return false;
        try {
            java.lang.reflect.Field f = CarPropertyManager.class.getDeclaredField("mService");
            f.setAccessible(true);
            Object service = f.get(cpm);
            if (service == null) return false;
            Class<?> cpvClass = Class.forName("android.car.hardware.CarPropertyValue");
            Object cpv = cpvClass.getConstructor(int.class, int.class, Object.class)
                    .newInstance(id, area, Integer.valueOf(value));
            Class<?> iface = Class.forName("android.car.hardware.property.ICarProperty");
            java.lang.reflect.Method set = iface.getMethod("setProperty", cpvClass);
            set.invoke(service, cpv);
            return true;
        } catch (Throwable t) {
            Throwable cause = t;
            if (t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null) {
                cause = t.getCause();
            }
            if (appContext != null) {
                LogStore.add(appContext, "VhalGateway raw write failed: 0x"
                        + Integer.toHexString(id) + "=" + value + ": " + cause);
            }
            return false;
        }
    }

    public int readInt(int id, int area) {
        try {
            return cpm == null ? Integer.MIN_VALUE : cpm.getIntProperty(id, area);
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
    }

    public float readFloat(int id, int area) {
        if (cpm == null) return Float.NaN;
        try {
            return cpm.getFloatProperty(id, area);
        } catch (Throwable ignored) {
        }
        try {
            CarPropertyValue<?> value = cpm.getProperty(id, area);
            Object raw = value == null ? null : value.getValue();
            if (raw instanceof Number) return ((Number) raw).floatValue();
        } catch (Throwable ignored) {
        }
        return Float.NaN;
    }

    public Boolean readBool(int id, int area) {
        try {
            return cpm == null ? null : cpm.getBooleanProperty(id, area);
        } catch (Throwable t) {
            return null;
        }
    }

    public CarPropertyValue<?> readValue(int id, int area) {
        try {
            return cpm == null ? null : cpm.getProperty(id, area);
        } catch (Throwable t) {
            return null;
        }
    }

    public String describe() {
        CapabilityRegistry caps = capabilities;
        return "gateway=" + (cpm != null ? "connected" : "offline")
                + " properties=" + (caps == null ? 0 : caps.count());
    }

    public synchronized void close() {
        closeLocked();
        Log.i("VhalGateway", "closed");
    }

    private void closeLocked() {
        try {
            if (car != null) car.disconnect();
        } catch (Throwable ignored) {
        }
        car = null;
        cpm = null;
        capabilities = null;
    }
}

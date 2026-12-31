package com.ex2tools.iv.journey;

import android.car.hardware.CarPropertyValue;
import android.content.Context;

import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.vehicle.VhalGateway;

/** Сбор показаний для журнала поездок/зарядок (read-only VHAL + BMS). */
public final class ChargeProbe {

    private static final int BMS_SOE = 557885483;
    private static final int BMS_ODO = 557885580;
    private static final int HV_PACK_VOLT = 557885495;
    private static final int HV_BUS_VOLT = 557887508;
    private static final int HV_BAT_CURR = 557885494;
    private static final int CHARGE_PORT_CONNECTION = 557887621;
    private static final int CHARGE_WORK_VOLTAGE = 605290752;
    private static final int CHARGE_WORK_CURRENT = 605291008;

    public static final class Sample {
        public long nowMs;
        public boolean parked;
        public Boolean switchedOn;
        public double speedKmh = Double.NaN;
        public double odometerKm = Double.NaN;
        public double socPercent = Double.NaN;
        public double soeKwh = Double.NaN;
        public double powerKw = Double.NaN;
        public boolean activelyCharging;
        public int chargeLimitPercent = 100;
    }

    private ChargeProbe() {
    }

    public static Sample sample(Context c) {
        Sample s = new Sample();
        s.nowMs = System.currentTimeMillis();
        VhalGateway g = VhalGateway.get();
        try {
            g.ensure(c);
        } catch (Throwable ignored) {
        }
        try {
            s.socPercent = Telemetry.socRaw(c);
        } catch (Throwable ignored) {
        }
        try {
            s.odometerKm = Telemetry.odometerKm(c);
            if (!Double.isFinite(s.odometerKm)) {
                Double odo = number(g, BMS_ODO, 0);
                if (odo != null && odo >= 1.0 && odo <= 2_000_000.0) s.odometerKm = odo;
            }
        } catch (Throwable ignored) {
        }
        try {
            float v = g.readFloat(CarProps.PERF_VEHICLE_SPEED, 0);
            if (!Float.isFinite(v)) {
                float esc = g.readFloat(CarProps.ESC_SPEED, 0);
                if (Float.isFinite(esc)) v = esc * 0.05625f;
            }
            if (Float.isFinite(v)) s.speedKmh = Math.abs(v);
        } catch (Throwable ignored) {
        }
        try {
            s.parked = parked(g);
        } catch (Throwable ignored) {
        }
        try {
            s.switchedOn = Telemetry.ignitionOn();
        } catch (Throwable ignored) {
        }
        try {
            Double soe = number(g, BMS_SOE, 0);
            if (soe != null) {
                if (soe <= 100.0) s.soeKwh = soe / 100.0 * JourneyMath.BATTERY_KWH;
                else if (soe <= 1000.0) s.soeKwh = soe / 1000.0 * JourneyMath.BATTERY_KWH;
            }
        } catch (Throwable ignored) {
        }
        Double packCurrent = null;
        try {
            Double volt = number(g, HV_PACK_VOLT, 0);
            if (volt == null) volt = number(g, HV_BUS_VOLT, 0);
            packCurrent = number(g, HV_BAT_CURR, 0);
            Double workVolt = number(g, CHARGE_WORK_VOLTAGE, 0);
            Double workCurr = number(g, CHARGE_WORK_CURRENT, 0);
            s.powerKw = power(volt, packCurrent);
            if (!Double.isFinite(s.powerKw)) s.powerKw = power(workVolt, workCurr);
            s.activelyCharging = activelyCharging(g, s.socPercent, packCurrent, workCurr);
        } catch (Throwable ignored) {
            s.activelyCharging = false;
        }
        return s;
    }

    /** Мгновенная мощность ВВБ в кВт (для Engine Sound и диагностики). */
    public static double instantPowerKw(Context c) {
        try {
            VhalGateway g = VhalGateway.get();
            try {
                g.ensure(c);
            } catch (Throwable ignored) {
            }
            Double volt = number(g, HV_PACK_VOLT, 0);
            if (volt == null) volt = number(g, HV_BUS_VOLT, 0);
            Double cur = number(g, HV_BAT_CURR, 0);
            double p = power(volt, cur);
            if (!Double.isFinite(p)) {
                p = power(number(g, CHARGE_WORK_VOLTAGE, 0), number(g, CHARGE_WORK_CURRENT, 0));
            }
            return p;
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    private static double power(Double volt, Double curr) {
        if (volt == null || curr == null) return Double.NaN;
        double v = volt;
        double i = curr;
        if (v > 100.0 && v < 1000.0 && v > 600.0) v = v / 10.0;
        if (v > 600.0) v = v / 10.0;
        if (Math.abs(i) > 500.0) i = i / 10.0;
        if (v < 20.0 || v > 900.0 || Math.abs(i) > 2000.0) return Double.NaN;
        return v * i / 1000.0;
    }

    private static boolean activelyCharging(VhalGateway g, double soc, Double packCurrent,
                                            Double workCurrent) {
        if (!Double.isFinite(soc) || soc < 0.0 || soc >= 99.5) return false;
        if (workCurrent != null && Double.isFinite(workCurrent)) {
            return Math.abs(workCurrent) > 0.5;
        }
        Integer port = integer(g, CHARGE_PORT_CONNECTION, 0);
        if (port != null && port > 0 && packCurrent != null && Double.isFinite(packCurrent)) {
            return packCurrent < -0.5;
        }
        return false;
    }

    private static Double number(VhalGateway g, int id, int area) {
        try {
            CarPropertyValue<?> v = g.readValue(id, area);
            if (v == null || v.getStatus() != CarPropertyValue.STATUS_AVAILABLE) return null;
            Object raw = v.getValue();
            if (raw instanceof Number) return ((Number) raw).doubleValue();
            if (raw instanceof Boolean) return ((Boolean) raw) ? 1.0 : 0.0;
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Стоянка по тем же правилам, что и BodyController: адаптер EX2 может
     * вернуть GEAR_SELECTION уже как Android GEAR_PARK=4, а сырое значение
     * парковки у вендора равно 1.
     */
    private static boolean parked(VhalGateway g) {
        CarPropertyValue<?> vendor = available(g, CarProps.GEAR_SELECTION_VENDOR, 0);
        if (vendor != null && vendor.getValue() instanceof Integer gear) {
            int park = vendor.getPropertyId() == CarProps.GEAR
                    ? CarProps.GEAR_PARK : CarProps.GEAR_SELECTION_VENDOR_PARK;
            return gear == park;
        }
        Integer standard = integer(g, CarProps.GEAR, 0);
        return standard != null && standard == CarProps.GEAR_PARK;
    }

    private static CarPropertyValue<?> available(VhalGateway g, int id, int area) {
        try {
            CarPropertyValue<?> v = g.readValue(id, area);
            if (v == null || v.getStatus() != CarPropertyValue.STATUS_AVAILABLE) return null;
            return v;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Integer integer(VhalGateway g, int id, int area) {
        CarPropertyValue<?> v = available(g, id, area);
        if (v != null && v.getValue() instanceof Number number) {
            return number.intValue();
        }
        try {
            int raw = g.readInt(id, area);
            return raw == Integer.MIN_VALUE ? null : raw;
        } catch (Throwable ignored) {
            return null;
        }
    }
}

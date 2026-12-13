package com.ex2tools.iv.service;

final class ParkingInfo {
    static String temperature(float value) {
        if (!Float.isFinite(value)) return "—";
        return Integer.toString(Math.round(value)).replace('-', '−') + " °C";
    }
}

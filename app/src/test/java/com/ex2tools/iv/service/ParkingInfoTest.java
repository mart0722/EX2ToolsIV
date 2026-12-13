package com.ex2tools.iv.service;

import org.junit.Test;
import static org.junit.Assert.*;

public class ParkingInfoTest {
    @Test public void outsideTemperature() {
        assertEquals("−5 °C", ParkingInfo.temperature(-5.1f));
        assertEquals("0 °C", ParkingInfo.temperature(-0.2f));
        assertEquals("12 °C", ParkingInfo.temperature(11.9f));
        assertEquals("—", ParkingInfo.temperature(Float.NaN));
    }
}

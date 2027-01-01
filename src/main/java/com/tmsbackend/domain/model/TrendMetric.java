package com.tmsbackend.domain.model;

import java.util.EnumSet;
import java.util.Set;

// The readings the Trend screen can chart. Each is stored per reading in
// irtcc_readings / device2243_readings / device2241b_readings; a 2243 device
// only records OTI/WTI, a 2241B only its channel temperatures.
// Mirrors tms/src/features/trend/trendMetrics.ts - keep in sync by hand.
public enum TrendMetric {
    OTI_TEMPERATURE(DeviceType.IRTCC, DeviceType.DEVICE_2243),
    OTI_TEMPERATURE_MAX(DeviceType.IRTCC),
    WTI_TEMPERATURE(DeviceType.IRTCC, DeviceType.DEVICE_2243),
    WTI_TEMPERATURE_MAX(DeviceType.IRTCC),
    TAP_POSITION(DeviceType.IRTCC),
    PT_VOLTAGE(DeviceType.IRTCC),
    ACTUAL_PT_VOLTAGE(DeviceType.IRTCC),
    CH1_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH2_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH3_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH4_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH5_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH6_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH7_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH8_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH9_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH10_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH11_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH12_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH13_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH14_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH15_TEMPERATURE(DeviceType.DEVICE_2241B),
    CH16_TEMPERATURE(DeviceType.DEVICE_2241B);

    private final Set<DeviceType> deviceTypes;

    TrendMetric(DeviceType first, DeviceType... rest) {
        this.deviceTypes = EnumSet.of(first, rest);
    }

    public boolean supports(DeviceType deviceType) {
        return deviceTypes.contains(deviceType);
    }
}

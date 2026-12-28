package com.tmsbackend.domain.model;

// The readings the Trend screen can chart. Each is stored per reading in
// irtcc_readings / device2243_readings; a 2243 device only records OTI/WTI.
// Mirrors tms/src/features/trend/trendMetrics.ts - keep in sync by hand.
public enum TrendMetric {
    OTI_TEMPERATURE(true, true),
    OTI_TEMPERATURE_MAX(true, false),
    WTI_TEMPERATURE(true, true),
    WTI_TEMPERATURE_MAX(true, false),
    TAP_POSITION(true, false),
    PT_VOLTAGE(true, false),
    ACTUAL_PT_VOLTAGE(true, false);

    private final boolean irtcc;
    private final boolean device2243;

    TrendMetric(boolean irtcc, boolean device2243) {
        this.irtcc = irtcc;
        this.device2243 = device2243;
    }

    public boolean supports(DeviceType deviceType) {
        return deviceType == DeviceType.IRTCC ? irtcc : device2243;
    }
}

package com.tmsbackend.domain.model;

import java.time.Instant;

// One on/off (or mode) change of a hardware signal on a device, e.g.
// "PT Fail" -> "ON" at 10:47:02. signal is a stable key (PT_FAIL, ANN_0, ...)
// for filtering; label is the human-readable name shown in the Event Log.
public record DeviceEvent(String deviceId, Instant occurredAt, String signal, String label, String state) {
}

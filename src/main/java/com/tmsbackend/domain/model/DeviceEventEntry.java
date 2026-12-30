package com.tmsbackend.domain.model;

import java.time.Instant;

// A stored DeviceEvent joined with the names the Event Log shows next to it.
public record DeviceEventEntry(
        long id,
        Instant occurredAt,
        String transformerId,
        String transformerName,
        String deviceId,
        String deviceName,
        String signal,
        String label,
        String state) {
}

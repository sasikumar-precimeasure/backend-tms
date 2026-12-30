package com.tmsbackend.infrastructure.web.dto;

import com.tmsbackend.domain.model.DeviceEvent;
import com.tmsbackend.domain.model.DeviceEventEntry;
import java.time.Instant;
import java.util.List;

public class DeviceEventDto {
    // Gateway -> backend: the on/off changes detected since its last send.
    public record BatchRequest(List<EventIn> events) {
        public List<DeviceEvent> toDomain() {
            return events == null ? List.of() : events.stream().map(EventIn::toDomain).toList();
        }
    }

    public record EventIn(String deviceId, Instant occurredAt, String signal, String label, String state) {
        DeviceEvent toDomain() {
            return new DeviceEvent(deviceId, occurredAt, signal, label, state);
        }
    }

    public record BatchResponse(int stored, int skipped) {
    }

    public record EventRow(
            long id,
            Instant occurredAt,
            String transformerId,
            String transformerName,
            String deviceId,
            String deviceName,
            String signal,
            String label,
            String state) {
        public static EventRow from(DeviceEventEntry e) {
            return new EventRow(
                    e.id(), e.occurredAt(), e.transformerId(), e.transformerName(), e.deviceId(), e.deviceName(),
                    e.signal(), e.label(), e.state());
        }
    }
}

package com.tmsbackend.application.usecase;

import com.tmsbackend.domain.model.DeviceEvent;
import com.tmsbackend.domain.model.DeviceEventEntry;
import com.tmsbackend.domain.model.PagedResult;
import com.tmsbackend.domain.port.DeviceEventRepositoryPort;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// Event Log: stores the on/off changes the gateway service detects, and
// pages / exports them over a date range for the Event Log screen.
@Component
public class DeviceEventLogUseCase {
    public static class InvalidEventLogRequestException extends RuntimeException {
        public InvalidEventLogRequestException(String message) {
            super(message);
        }
    }

    public record RecordResult(int stored, int skipped) {
    }

    static final Duration MAX_RANGE = Duration.ofDays(366);
    static final int MAX_PAGE_SIZE = 500;
    public static final int MAX_EXPORT_ROWS = 50_000;
    private static final int MAX_BATCH = 5_000;

    private final DeviceEventRepositoryPort repository;

    public DeviceEventLogUseCase(DeviceEventRepositoryPort repository) {
        this.repository = repository;
    }

    @Transactional
    public RecordResult record(List<DeviceEvent> events) {
        if (events.size() > MAX_BATCH) {
            throw new InvalidEventLogRequestException("At most " + MAX_BATCH + " events per batch");
        }
        List<DeviceEvent> wellFormed = events.stream().filter(DeviceEventLogUseCase::isWellFormed).toList();
        Set<String> known = repository.findExistingDeviceIds(
                wellFormed.stream().map(DeviceEvent::deviceId).collect(Collectors.toSet()));
        List<DeviceEvent> storable = wellFormed.stream().filter(e -> known.contains(e.deviceId())).toList();
        if (!storable.isEmpty()) {
            repository.insertAll(storable);
        }
        return new RecordResult(storable.size(), events.size() - storable.size());
    }

    private static boolean isWellFormed(DeviceEvent e) {
        return e.deviceId() != null && !e.deviceId().isBlank()
                && e.occurredAt() != null
                && fits(e.signal(), 50) && fits(e.label(), 100) && fits(e.state(), 30);
    }

    private static boolean fits(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }

    public PagedResult<DeviceEventEntry> page(String transformerId, String deviceId, Instant from, Instant to, int page, int pageSize) {
        validateRange(from, to);
        if (page < 1 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new InvalidEventLogRequestException("page must be >= 1 and pageSize between 1 and " + MAX_PAGE_SIZE);
        }
        return repository.findPage(blankToNull(transformerId), blankToNull(deviceId), from, to, page, pageSize);
    }

    public List<DeviceEventEntry> export(String transformerId, String deviceId, Instant from, Instant to) {
        validateRange(from, to);
        return repository.findAll(blankToNull(transformerId), blankToNull(deviceId), from, to, MAX_EXPORT_ROWS);
    }

    private static void validateRange(Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw new InvalidEventLogRequestException("Start must be before end");
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            throw new InvalidEventLogRequestException("The range can be at most " + MAX_RANGE.toDays() + " days");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}

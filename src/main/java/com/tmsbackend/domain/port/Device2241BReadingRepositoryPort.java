package com.tmsbackend.domain.port;

import com.tmsbackend.domain.model.Device2241BReading;
import com.tmsbackend.domain.model.PagedResult;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface Device2241BReadingRepositoryPort {
    // Idempotent on (deviceId, recordedAt), like the other reading tables.
    void save(Device2241BReading reading);

    Optional<Device2241BReading> findLatest(String deviceId);

    // Newest first, inclusive [from, to]; page is 1-based.
    PagedResult<Device2241BReading> findByDeviceAndDateRange(String deviceId, Instant from, Instant to, int page, int pageSize);

    List<Device2241BReading> findAllByDeviceAndDateRange(String deviceId, Instant from, Instant to);
}

package com.tmsbackend.application.usecase;

import com.tmsbackend.domain.model.Device2241BReading;
import com.tmsbackend.domain.model.PagedResult;
import com.tmsbackend.domain.port.Device2241BReadingRepositoryPort;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

// Test fake: a 2241B reading store with nothing in it.
class EmptyDevice2241BReadings implements Device2241BReadingRepositoryPort {
    @Override
    public void save(Device2241BReading reading) {
    }

    @Override
    public Optional<Device2241BReading> findLatest(String deviceId) {
        return Optional.empty();
    }

    @Override
    public PagedResult<Device2241BReading> findByDeviceAndDateRange(String deviceId, Instant from, Instant to, int page, int pageSize) {
        return new PagedResult<>(List.of(), 0, page, pageSize);
    }

    @Override
    public List<Device2241BReading> findAllByDeviceAndDateRange(String deviceId, Instant from, Instant to) {
        return List.of();
    }
}

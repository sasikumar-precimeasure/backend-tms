package com.tmsbackend.application.usecase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tmsbackend.domain.model.DeviceEvent;
import com.tmsbackend.domain.model.DeviceEventEntry;
import com.tmsbackend.domain.model.PagedResult;
import com.tmsbackend.domain.port.DeviceEventRepositoryPort;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DeviceEventLogUseCaseTest {
    private static final Instant T0 = Instant.parse("2026-12-30T10:00:00Z");

    private static class FakeRepository implements DeviceEventRepositoryPort {
        final Set<String> devices = Set.of("dev-1", "dev-2");
        final List<DeviceEvent> inserted = new ArrayList<>();
        String lastTransformerId = "unset";
        String lastDeviceId = "unset";

        @Override
        public Set<String> findExistingDeviceIds(Set<String> deviceIds) {
            return deviceIds.stream().filter(devices::contains).collect(Collectors.toSet());
        }

        @Override
        public void insertAll(List<DeviceEvent> events) {
            inserted.addAll(events);
        }

        @Override
        public PagedResult<DeviceEventEntry> findPage(
                String transformerId, String deviceId, Instant from, Instant to, int page, int pageSize) {
            lastTransformerId = transformerId;
            lastDeviceId = deviceId;
            return new PagedResult<>(List.of(), 0, page, pageSize);
        }

        @Override
        public List<DeviceEventEntry> findAll(String transformerId, String deviceId, Instant from, Instant to, int limit) {
            return List.of();
        }
    }

    private final FakeRepository repository = new FakeRepository();
    private final DeviceEventLogUseCase useCase = new DeviceEventLogUseCase(repository);

    private static DeviceEvent event(String deviceId) {
        return new DeviceEvent(deviceId, T0, "PT_FAIL", "PT Fail", "ON");
    }

    @Test
    void storesEventsForKnownDevices() {
        var result = useCase.record(List.of(event("dev-1"), event("dev-2")));
        assertEquals(2, result.stored());
        assertEquals(0, result.skipped());
        assertEquals(2, repository.inserted.size());
    }

    @Test
    void skipsUnknownDevicesInsteadOfFailingTheBatch() {
        var result = useCase.record(List.of(event("dev-1"), event("gone")));
        assertEquals(1, result.stored());
        assertEquals(1, result.skipped());
        assertEquals("dev-1", repository.inserted.get(0).deviceId());
    }

    @Test
    void skipsMalformedEvents() {
        var result = useCase.record(List.of(
                new DeviceEvent("dev-1", null, "PT_FAIL", "PT Fail", "ON"),
                new DeviceEvent("dev-1", T0, "", "PT Fail", "ON"),
                new DeviceEvent("dev-1", T0, "PT_FAIL", "PT Fail", "X".repeat(31)),
                event("dev-1")));
        assertEquals(1, result.stored());
        assertEquals(3, result.skipped());
    }

    @Test
    void emptyBatchStoresNothing() {
        var result = useCase.record(List.of());
        assertEquals(0, result.stored());
        assertEquals(0, repository.inserted.size());
    }

    @Test
    void rejectsStartNotBeforeEnd() {
        assertThrows(DeviceEventLogUseCase.InvalidEventLogRequestException.class,
                () -> useCase.page(null, null, T0, T0, 1, 50));
    }

    @Test
    void rejectsRangeOverOneYear() {
        assertThrows(DeviceEventLogUseCase.InvalidEventLogRequestException.class,
                () -> useCase.page(null, null, T0, T0.plus(Duration.ofDays(367)), 1, 50));
    }

    @Test
    void rejectsBadPaging() {
        assertThrows(DeviceEventLogUseCase.InvalidEventLogRequestException.class,
                () -> useCase.page(null, null, T0, T0.plusSeconds(60), 0, 50));
        assertThrows(DeviceEventLogUseCase.InvalidEventLogRequestException.class,
                () -> useCase.page(null, null, T0, T0.plusSeconds(60), 1, 501));
    }

    @Test
    void blankFiltersMeanAll() {
        useCase.page(" ", "", T0, T0.plusSeconds(60), 1, 50);
        assertNull(repository.lastTransformerId);
        assertNull(repository.lastDeviceId);
    }
}

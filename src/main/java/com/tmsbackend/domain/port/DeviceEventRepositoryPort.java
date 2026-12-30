package com.tmsbackend.domain.port;

import com.tmsbackend.domain.model.DeviceEvent;
import com.tmsbackend.domain.model.DeviceEventEntry;
import com.tmsbackend.domain.model.PagedResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;

public interface DeviceEventRepositoryPort {
    // Ids of the given devices that exist - events for any other device are
    // dropped rather than failing the whole batch.
    Set<String> findExistingDeviceIds(Set<String> deviceIds);

    void insertAll(List<DeviceEvent> events);

    // transformerId / deviceId are optional (null = all). Newest first.
    PagedResult<DeviceEventEntry> findPage(String transformerId, String deviceId, Instant from, Instant to, int page, int pageSize);

    List<DeviceEventEntry> findAll(String transformerId, String deviceId, Instant from, Instant to, int limit);
}

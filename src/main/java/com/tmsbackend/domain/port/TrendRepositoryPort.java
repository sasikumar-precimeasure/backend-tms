package com.tmsbackend.domain.port;

import com.tmsbackend.domain.model.DeviceType;
import com.tmsbackend.domain.model.TrendMetric;
import com.tmsbackend.domain.model.TrendPoint;
import java.time.Instant;
import java.util.List;
import java.util.Set;

public interface TrendRepositoryPort {
    // Stored readings for one device in the inclusive [from, to] range,
    // grouped into fixed slots of bucketSeconds (aligned to the Unix epoch),
    // oldest first. Slots with no readings at all are not returned.
    List<TrendPoint> findBuckets(
            DeviceType deviceType, String deviceId, Instant from, Instant to, long bucketSeconds, Set<TrendMetric> metrics);
}

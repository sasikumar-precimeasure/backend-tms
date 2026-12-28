package com.tmsbackend.application.usecase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tmsbackend.domain.model.Device;
import com.tmsbackend.domain.model.DeviceType;
import com.tmsbackend.domain.model.TrendMetric;
import com.tmsbackend.domain.model.TrendPoint;
import com.tmsbackend.domain.port.TopologyRepositoryPort;
import com.tmsbackend.domain.port.TrendRepositoryPort;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class GetTrendUseCaseTest {
    private static final Instant FROM = Instant.parse("2026-12-01T00:00:00Z");

    private final AtomicLong lastBucket = new AtomicLong();

    private GetTrendUseCase useCase(Device device) {
        // Only findDevice is used by GetTrendUseCase - a proxy avoids
        // stubbing every other TopologyRepositoryPort method.
        TopologyRepositoryPort topology = (TopologyRepositoryPort) Proxy.newProxyInstance(
                TopologyRepositoryPort.class.getClassLoader(),
                new Class<?>[] {TopologyRepositoryPort.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("findDevice")) {
                        return device != null && device.id().equals(args[0]) ? Optional.of(device) : Optional.empty();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        TrendRepositoryPort trends = (type, id, from, to, bucketSeconds, metrics) -> {
            lastBucket.set(bucketSeconds);
            return List.of(new TrendPoint(from, java.util.Map.of()));
        };
        return new GetTrendUseCase(topology, trends);
    }

    private static Device irtcc() {
        return new Device("d1", "g1", "TR1 IRTCC", 1, DeviceType.IRTCC, true);
    }

    @Test
    void picksSmallestRoundSlotThatKeepsRangeWithinMaxPoints() {
        assertEquals(60, GetTrendUseCase.bucketSecondsFor(Duration.ofHours(1)));
        assertEquals(120, GetTrendUseCase.bucketSecondsFor(Duration.ofHours(24))); // 1440 min -> 720 slots
        assertEquals(900, GetTrendUseCase.bucketSecondsFor(Duration.ofDays(7))); // 672 slots
        assertEquals(10800, GetTrendUseCase.bucketSecondsFor(Duration.ofDays(90))); // 720 slots
    }

    @Test
    void returnsBucketsForValidRequest() {
        var result = useCase(irtcc()).getTrend("d1", FROM, FROM.plus(Duration.ofDays(7)),
                Set.of(TrendMetric.OTI_TEMPERATURE, TrendMetric.TAP_POSITION));
        assertEquals(900, result.bucketSeconds());
        assertEquals(900, lastBucket.get());
        assertEquals(1, result.points().size());
        assertTrue(result.metrics().contains(TrendMetric.TAP_POSITION));
    }

    @Test
    void rejectsStartNotBeforeEnd() {
        assertThrows(GetTrendUseCase.InvalidTrendRequestException.class,
                () -> useCase(irtcc()).getTrend("d1", FROM, FROM, Set.of(TrendMetric.OTI_TEMPERATURE)));
    }

    @Test
    void rejectsRangeOverNinetyDays() {
        assertThrows(GetTrendUseCase.InvalidTrendRequestException.class,
                () -> useCase(irtcc()).getTrend("d1", FROM, FROM.plus(Duration.ofDays(91)), Set.of(TrendMetric.OTI_TEMPERATURE)));
    }

    @Test
    void rejectsNoMetrics() {
        assertThrows(GetTrendUseCase.InvalidTrendRequestException.class,
                () -> useCase(irtcc()).getTrend("d1", FROM, FROM.plus(Duration.ofDays(1)), Set.of()));
    }

    @Test
    void rejectsMetricNotRecordedFor2243() {
        Device d2243 = new Device("d2", "g1", "TR1 2243", 3, DeviceType.DEVICE_2243, true);
        assertThrows(GetTrendUseCase.InvalidTrendRequestException.class,
                () -> useCase(d2243).getTrend("d2", FROM, FROM.plus(Duration.ofDays(1)), Set.of(TrendMetric.TAP_POSITION)));
    }

    @Test
    void unknownDeviceIsNotFound() {
        assertThrows(GetTrendUseCase.DeviceNotFoundException.class,
                () -> useCase(irtcc()).getTrend("missing", FROM, FROM.plus(Duration.ofDays(1)), Set.of(TrendMetric.OTI_TEMPERATURE)));
    }
}

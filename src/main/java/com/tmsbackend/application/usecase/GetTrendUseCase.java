package com.tmsbackend.application.usecase;

import com.tmsbackend.domain.model.Device;
import com.tmsbackend.domain.model.TrendMetric;
import com.tmsbackend.domain.model.TrendPoint;
import com.tmsbackend.domain.port.TopologyRepositoryPort;
import com.tmsbackend.domain.port.TrendRepositoryPort;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

// Backs the Trend screen: stored readings for one device over a start/end
// range, thinned server-side to at most MAX_POINTS time slots (avg/min/max
// per slot) so a 90-day range at one reading a minute (~130k rows) still
// charts quickly. Read-only, like GetDataLogUseCase.
@Component
public class GetTrendUseCase {
    public static final Duration MAX_RANGE = Duration.ofDays(90);
    public static final int MAX_POINTS = 1000;

    // Slot sizes in seconds. The smallest is one minute (the default
    // readings push interval - smaller slots would just be empty); the
    // first step that keeps the range within MAX_POINTS is used, so slots
    // stay on round, readable boundaries (5 min, 1 h, ...).
    static final long[] BUCKET_STEPS = {
        60, 120, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200, 86400
    };

    public static class DeviceNotFoundException extends RuntimeException {
        public DeviceNotFoundException(String deviceId) {
            super("Device " + deviceId + " was not found");
        }
    }

    public static class InvalidTrendRequestException extends RuntimeException {
        public InvalidTrendRequestException(String message) {
            super(message);
        }
    }

    public record TrendResult(Device device, Instant from, Instant to, long bucketSeconds, Set<TrendMetric> metrics,
            List<TrendPoint> points) {
    }

    private final TopologyRepositoryPort topologyRepository;
    private final TrendRepositoryPort trendRepository;

    public GetTrendUseCase(TopologyRepositoryPort topologyRepository, TrendRepositoryPort trendRepository) {
        this.topologyRepository = topologyRepository;
        this.trendRepository = trendRepository;
    }

    public TrendResult getTrend(String deviceId, Instant from, Instant to, Set<TrendMetric> metrics) {
        if (!from.isBefore(to)) {
            throw new InvalidTrendRequestException("Start must be before end");
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            throw new InvalidTrendRequestException("Range can be at most " + MAX_RANGE.toDays() + " days");
        }
        if (metrics == null || metrics.isEmpty()) {
            throw new InvalidTrendRequestException("Select at least one parameter");
        }
        Device device = topologyRepository.findDevice(deviceId).orElseThrow(() -> new DeviceNotFoundException(deviceId));
        Set<TrendMetric> unsupported = EnumSet.noneOf(TrendMetric.class);
        metrics.stream().filter(m -> !m.supports(device.deviceType())).forEach(unsupported::add);
        if (!unsupported.isEmpty()) {
            throw new InvalidTrendRequestException("Not recorded for this device: " + unsupported);
        }

        long bucketSeconds = bucketSecondsFor(Duration.between(from, to));
        Set<TrendMetric> selected = EnumSet.copyOf(metrics);
        List<TrendPoint> points = trendRepository.findBuckets(device.deviceType(), deviceId, from, to, bucketSeconds, selected);
        return new TrendResult(device, from, to, bucketSeconds, selected, points);
    }

    static long bucketSecondsFor(Duration range) {
        long seconds = range.toSeconds();
        for (long step : BUCKET_STEPS) {
            if (seconds / step <= MAX_POINTS) {
                return step;
            }
        }
        return BUCKET_STEPS[BUCKET_STEPS.length - 1];
    }
}

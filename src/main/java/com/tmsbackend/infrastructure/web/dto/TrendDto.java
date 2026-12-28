package com.tmsbackend.infrastructure.web.dto;

import com.tmsbackend.application.usecase.GetTrendUseCase;
import com.tmsbackend.domain.model.TrendMetric;
import com.tmsbackend.domain.model.TrendPoint;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Matches tms/src/features/trend/slice.ts's TrendResponse.
public record TrendDto(String deviceId, String deviceType, Instant from, Instant to, long bucketSeconds,
        List<TrendMetric> metrics, List<PointDto> points) {

    public record StatsDto(double avg, double min, double max) {
    }

    public record PointDto(Instant time, Map<TrendMetric, StatsDto> values) {
        static PointDto from(TrendPoint point) {
            Map<TrendMetric, StatsDto> values = new LinkedHashMap<>();
            point.values().forEach((metric, s) -> values.put(metric, new StatsDto(s.avg(), s.min(), s.max())));
            return new PointDto(point.time(), values);
        }
    }

    public static TrendDto from(GetTrendUseCase.TrendResult result) {
        return new TrendDto(
                result.device().id(),
                result.device().deviceType().name(),
                result.from(),
                result.to(),
                result.bucketSeconds(),
                result.metrics().stream().sorted().toList(),
                result.points().stream().map(PointDto::from).toList());
    }
}

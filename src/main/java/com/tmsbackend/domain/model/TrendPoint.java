package com.tmsbackend.domain.model;

import java.time.Instant;
import java.util.Map;

// One time slot of a trend: every stored reading whose recordedAt falls in
// [time, time + bucketSeconds) summarised per metric. A metric with no
// stored value in the slot is absent from `values` (the chart shows a gap).
public record TrendPoint(Instant time, Map<TrendMetric, Stats> values) {
    public record Stats(double avg, double min, double max) {
    }
}

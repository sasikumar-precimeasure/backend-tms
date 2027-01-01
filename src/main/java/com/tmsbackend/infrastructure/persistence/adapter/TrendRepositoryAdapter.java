package com.tmsbackend.infrastructure.persistence.adapter;

import com.tmsbackend.domain.model.DeviceType;
import com.tmsbackend.domain.model.TrendMetric;
import com.tmsbackend.domain.model.TrendPoint;
import com.tmsbackend.domain.port.TrendRepositoryPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

// Time-bucketed avg/min/max over the readings tables in one GROUP BY - done
// in SQL rather than loading every row through JPA, since a long range can
// hold 100k+ readings. Column and table names come only from the fixed maps
// below (never from request input), so building the SQL string is safe.
@Component
public class TrendRepositoryAdapter implements TrendRepositoryPort {
    private static final Map<TrendMetric, String> IRTCC_COLUMNS = new EnumMap<>(Map.of(
            TrendMetric.OTI_TEMPERATURE, "oti_temperature",
            TrendMetric.OTI_TEMPERATURE_MAX, "oti_temperature_max",
            TrendMetric.WTI_TEMPERATURE, "wti_temperature",
            TrendMetric.WTI_TEMPERATURE_MAX, "wti_temperature_max",
            TrendMetric.TAP_POSITION, "tap_position",
            TrendMetric.PT_VOLTAGE, "pt_voltage",
            TrendMetric.ACTUAL_PT_VOLTAGE, "actual_pt_voltage"));

    private static final Map<TrendMetric, String> DEVICE_2243_COLUMNS = new EnumMap<>(Map.of(
            TrendMetric.OTI_TEMPERATURE, "oti_temperature",
            TrendMetric.WTI_TEMPERATURE, "wti_temperature"));

    private static final Map<TrendMetric, String> DEVICE_2241B_COLUMNS = channelColumns();

    private static Map<TrendMetric, String> channelColumns() {
        Map<TrendMetric, String> columns = new EnumMap<>(TrendMetric.class);
        for (int n = 1; n <= 16; n++) {
            columns.put(TrendMetric.valueOf("CH" + n + "_TEMPERATURE"), "ch" + n + "_temperature");
        }
        return columns;
    }

    private final NamedParameterJdbcTemplate jdbc;

    public TrendRepositoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<TrendPoint> findBuckets(
            DeviceType deviceType, String deviceId, Instant from, Instant to, long bucketSeconds, Set<TrendMetric> metrics) {
        String table = switch (deviceType) {
            case IRTCC -> "irtcc_readings";
            case DEVICE_2243 -> "device2243_readings";
            case DEVICE_2241B -> "device2241b_readings";
        };
        Map<TrendMetric, String> columns = switch (deviceType) {
            case IRTCC -> IRTCC_COLUMNS;
            case DEVICE_2243 -> DEVICE_2243_COLUMNS;
            case DEVICE_2241B -> DEVICE_2241B_COLUMNS;
        };
        List<TrendMetric> selected = metrics.stream().filter(columns::containsKey).sorted().toList();
        if (selected.isEmpty()) {
            return List.of();
        }

        StringBuilder sql = new StringBuilder(
                "select floor(extract(epoch from recorded_at) / :bucket)::bigint * :bucket as bucket_epoch");
        for (int i = 0; i < selected.size(); i++) {
            String column = columns.get(selected.get(i));
            sql.append(", avg(").append(column).append(") as m").append(i).append("_avg")
                    .append(", min(").append(column).append(") as m").append(i).append("_min")
                    .append(", max(").append(column).append(") as m").append(i).append("_max");
        }
        sql.append(" from ").append(table)
                .append(" where device_id = :deviceId and recorded_at >= :from and recorded_at <= :to")
                .append(" group by bucket_epoch order by bucket_epoch");

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("bucket", bucketSeconds)
                .addValue("deviceId", deviceId)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(to));

        return jdbc.query(sql.toString(), params, (rs, rowNum) -> toPoint(rs, selected));
    }

    private static TrendPoint toPoint(ResultSet rs, List<TrendMetric> selected) throws SQLException {
        Map<TrendMetric, TrendPoint.Stats> values = new EnumMap<>(TrendMetric.class);
        for (int i = 0; i < selected.size(); i++) {
            Number avg = (Number) rs.getObject("m" + i + "_avg");
            if (avg == null) {
                continue; // no stored value for this metric in the slot
            }
            Number min = (Number) rs.getObject("m" + i + "_min");
            Number max = (Number) rs.getObject("m" + i + "_max");
            values.put(selected.get(i), new TrendPoint.Stats(avg.doubleValue(), min.doubleValue(), max.doubleValue()));
        }
        return new TrendPoint(Instant.ofEpochSecond(rs.getLong("bucket_epoch")), values);
    }
}

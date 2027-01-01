package com.tmsbackend.infrastructure.persistence.adapter;

import com.tmsbackend.domain.model.Device2241BReading;
import com.tmsbackend.domain.model.PagedResult;
import com.tmsbackend.domain.port.Device2241BReadingRepositoryPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

// Plain JDBC for device2241b_readings - 16 channels x 3 values is 48 columns,
// so the column list is generated rather than spelled out in a JPA entity.
@Component
public class Device2241BReadingRepositoryAdapter implements Device2241BReadingRepositoryPort {
    private static final String[] SCALAR_COLUMNS = {
        "auto_mode", "fan_setpoint", "fan_diff", "alarm_setpoint", "alarm_diff", "trip_setpoint", "trip_diff",
        "scan_speed", "current_output_channel", "fan_relay_delay", "alarm_relay_delay", "trip_relay_delay",
        "channel_enable_mask",
    };
    private static final List<String> COLUMNS = buildColumns();
    private static final String SELECT = "select device_id, recorded_at, " + String.join(", ", COLUMNS) + " from device2241b_readings";

    private final NamedParameterJdbcTemplate jdbc;

    public Device2241BReadingRepositoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static List<String> buildColumns() {
        List<String> columns = new ArrayList<>(List.of(SCALAR_COLUMNS));
        for (int n = 1; n <= Device2241BReading.CHANNEL_COUNT; n++) {
            columns.add("ch" + n + "_temperature");
            columns.add("ch" + n + "_temperature_max");
            columns.add("ch" + n + "_status");
        }
        return columns;
    }

    @Override
    public void save(Device2241BReading r) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("device_id", r.deviceId())
                .addValue("recorded_at", Timestamp.from(r.recordedAt()))
                .addValue("auto_mode", r.autoMode())
                .addValue("fan_setpoint", r.fanSetpoint())
                .addValue("fan_diff", r.fanDiff())
                .addValue("alarm_setpoint", r.alarmSetpoint())
                .addValue("alarm_diff", r.alarmDiff())
                .addValue("trip_setpoint", r.tripSetpoint())
                .addValue("trip_diff", r.tripDiff())
                .addValue("scan_speed", r.scanSpeed())
                .addValue("current_output_channel", r.currentOutputChannel())
                .addValue("fan_relay_delay", r.fanRelayDelay())
                .addValue("alarm_relay_delay", r.alarmRelayDelay())
                .addValue("trip_relay_delay", r.tripRelayDelay())
                .addValue("channel_enable_mask", r.channelEnableMask());
        for (int n = 1; n <= Device2241BReading.CHANNEL_COUNT; n++) {
            Device2241BReading.Channel c = r.channel(n);
            p.addValue("ch" + n + "_temperature", c != null ? c.temperature() : null, java.sql.Types.DOUBLE);
            p.addValue("ch" + n + "_temperature_max", c != null ? c.temperatureMax() : null, java.sql.Types.DOUBLE);
            p.addValue("ch" + n + "_status", c != null ? c.status() : null, java.sql.Types.INTEGER);
        }
        String insertColumns = "device_id, recorded_at, " + String.join(", ", COLUMNS);
        String values = ":device_id, :recorded_at, " + String.join(", ", COLUMNS.stream().map(c -> ":" + c).toList());
        String updates = String.join(", ", COLUMNS.stream().map(c -> c + " = excluded." + c).toList());
        jdbc.update("insert into device2241b_readings (" + insertColumns + ") values (" + values + ")"
                + " on conflict (device_id, recorded_at) do update set " + updates, p);
    }

    @Override
    public Optional<Device2241BReading> findLatest(String deviceId) {
        List<Device2241BReading> rows = jdbc.query(
                SELECT + " where device_id = :deviceId order by recorded_at desc limit 1",
                new MapSqlParameterSource("deviceId", deviceId), Device2241BReadingRepositoryAdapter::toDomain);
        return rows.stream().findFirst();
    }

    @Override
    public PagedResult<Device2241BReading> findByDeviceAndDateRange(String deviceId, Instant from, Instant to, int page, int pageSize) {
        MapSqlParameterSource p = range(deviceId, from, to)
                .addValue("limit", pageSize)
                .addValue("offset", (long) (Math.max(page, 1) - 1) * pageSize);
        Long total = jdbc.queryForObject(
                "select count(*) from device2241b_readings where device_id = :deviceId and recorded_at >= :from and recorded_at <= :to",
                p, Long.class);
        List<Device2241BReading> items = jdbc.query(
                SELECT + " where device_id = :deviceId and recorded_at >= :from and recorded_at <= :to"
                        + " order by recorded_at desc limit :limit offset :offset",
                p, Device2241BReadingRepositoryAdapter::toDomain);
        return new PagedResult<>(items, total == null ? 0 : total, page, pageSize);
    }

    @Override
    public List<Device2241BReading> findAllByDeviceAndDateRange(String deviceId, Instant from, Instant to) {
        return jdbc.query(
                SELECT + " where device_id = :deviceId and recorded_at >= :from and recorded_at <= :to order by recorded_at desc",
                range(deviceId, from, to), Device2241BReadingRepositoryAdapter::toDomain);
    }

    private static MapSqlParameterSource range(String deviceId, Instant from, Instant to) {
        return new MapSqlParameterSource()
                .addValue("deviceId", deviceId)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(to));
    }

    private static Double dbl(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static Device2241BReading toDomain(ResultSet rs, int rowNum) throws SQLException {
        Integer mask = integer(rs, "channel_enable_mask");
        List<Device2241BReading.Channel> channels = new ArrayList<>();
        for (int n = 1; n <= Device2241BReading.CHANNEL_COUNT; n++) {
            Boolean enabled = mask == null ? null : ((mask >> (n - 1)) & 1) == 1;
            channels.add(new Device2241BReading.Channel(
                    n, enabled, dbl(rs, "ch" + n + "_temperature"), dbl(rs, "ch" + n + "_temperature_max"), integer(rs, "ch" + n + "_status")));
        }
        Boolean autoMode = (Boolean) rs.getObject("auto_mode");
        return new Device2241BReading(
                rs.getString("device_id"),
                rs.getTimestamp("recorded_at").toInstant(),
                autoMode,
                dbl(rs, "fan_setpoint"),
                dbl(rs, "fan_diff"),
                dbl(rs, "alarm_setpoint"),
                dbl(rs, "alarm_diff"),
                dbl(rs, "trip_setpoint"),
                dbl(rs, "trip_diff"),
                dbl(rs, "scan_speed"),
                dbl(rs, "current_output_channel"),
                dbl(rs, "fan_relay_delay"),
                dbl(rs, "alarm_relay_delay"),
                dbl(rs, "trip_relay_delay"),
                mask,
                channels);
    }
}

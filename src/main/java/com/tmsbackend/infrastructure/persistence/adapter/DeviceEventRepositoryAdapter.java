package com.tmsbackend.infrastructure.persistence.adapter;

import com.tmsbackend.domain.model.DeviceEvent;
import com.tmsbackend.domain.model.DeviceEventEntry;
import com.tmsbackend.domain.model.PagedResult;
import com.tmsbackend.domain.port.DeviceEventRepositoryPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Component;

// Plain JDBC: batch inserts from the gateway and a filtered, joined listing
// for the Event Log screen. The optional filters are written as
// "(:x is null or col = :x)" so one statement serves every combination.
@Component
public class DeviceEventRepositoryAdapter implements DeviceEventRepositoryPort {
    private static final String FROM_WHERE = """
             from device_events e
             join devices d on d.id = e.device_id
             join gateways g on g.id = d.gateway_id
             join transformers t on t.id = g.transformer_id
             where e.occurred_at >= :from and e.occurred_at <= :to
               and (cast(:transformerId as varchar) is null or t.id = :transformerId)
               and (cast(:deviceId as varchar) is null or d.id = :deviceId)
            """;
    private static final String SELECT = """
            select e.id, e.occurred_at, t.id as transformer_id, t.name as transformer_name,
                   d.id as device_id, d.name as device_name, e.signal, e.label, e.state
            """;
    private static final String ORDER = " order by e.occurred_at desc, e.id desc";

    private final NamedParameterJdbcTemplate jdbc;

    public DeviceEventRepositoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> findExistingDeviceIds(Set<String> deviceIds) {
        if (deviceIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList(
                "select id from devices where id in (:ids)", new MapSqlParameterSource("ids", deviceIds), String.class));
    }

    @Override
    public void insertAll(List<DeviceEvent> events) {
        SqlParameterSource[] batch = events.stream()
                .map(e -> new MapSqlParameterSource()
                        .addValue("deviceId", e.deviceId())
                        .addValue("occurredAt", Timestamp.from(e.occurredAt()))
                        .addValue("signal", e.signal())
                        .addValue("label", e.label())
                        .addValue("state", e.state()))
                .toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate(
                "insert into device_events (device_id, occurred_at, signal, label, state)"
                        + " values (:deviceId, :occurredAt, :signal, :label, :state)",
                batch);
    }

    @Override
    public PagedResult<DeviceEventEntry> findPage(
            String transformerId, String deviceId, Instant from, Instant to, int page, int pageSize) {
        MapSqlParameterSource params = filter(transformerId, deviceId, from, to)
                .addValue("limit", pageSize)
                .addValue("offset", (long) (page - 1) * pageSize);
        Long total = jdbc.queryForObject("select count(*)" + FROM_WHERE, params, Long.class);
        List<DeviceEventEntry> items = jdbc.query(
                SELECT + FROM_WHERE + ORDER + " limit :limit offset :offset", params, DeviceEventRepositoryAdapter::toEntry);
        return new PagedResult<>(items, total == null ? 0 : total, page, pageSize);
    }

    @Override
    public List<DeviceEventEntry> findAll(String transformerId, String deviceId, Instant from, Instant to, int limit) {
        MapSqlParameterSource params = filter(transformerId, deviceId, from, to).addValue("limit", limit);
        return jdbc.query(SELECT + FROM_WHERE + ORDER + " limit :limit", params, DeviceEventRepositoryAdapter::toEntry);
    }

    private static MapSqlParameterSource filter(String transformerId, String deviceId, Instant from, Instant to) {
        return new MapSqlParameterSource()
                .addValue("transformerId", transformerId)
                .addValue("deviceId", deviceId)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(to));
    }

    private static DeviceEventEntry toEntry(ResultSet rs, int rowNum) throws SQLException {
        return new DeviceEventEntry(
                rs.getLong("id"),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getString("transformer_id"),
                rs.getString("transformer_name"),
                rs.getString("device_id"),
                rs.getString("device_name"),
                rs.getString("signal"),
                rs.getString("label"),
                rs.getString("state"));
    }
}

package com.eqima.normalizer.repository;

import com.eqima.normalizer.model.CanonicalEvent;
import com.eqima.normalizer.model.EventType;
import com.eqima.normalizer.model.LogSource;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * Data access for {@link CanonicalEvent}.
 *
 * <p>Uses {@link JdbcTemplate} directly to:
 * <ul>
 *   <li>Insert events with {@code ON CONFLICT DO NOTHING} for idempotence.</li>
 *   <li>Query events with dynamic filters for the REST API.</li>
 * </ul>
 *
 * <p>The {@code fields} column is PostgreSQL {@code JSONB}. Jackson serializes it to a
 * JSON string passed via {@code CAST(? AS jsonb)} — no dependency on
 * {@code org.postgresql.util.PGobject} required at compile time.
 */
@Repository
public class EventRepository {

    private static final Logger log = LoggerFactory.getLogger(EventRepository.class);

    // CAST(? AS jsonb) lets us pass a plain String; PostgreSQL handles the conversion.
    private static final String INSERT_SQL = """
            INSERT INTO eqima_events
                (id, idempotence_key, event_timestamp, event_timestamp_ns,
                 source_instance, fluent_bit_tag, event_type, log_source,
                 stream, raw_log, fields, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
            ON CONFLICT (idempotence_key, event_timestamp) DO NOTHING
            """;

    private static final String INSERT_PARSE_ERROR_SQL = """
            INSERT INTO eqima_normalizer_errors (file_path, raw_line, error_message, occurred_at)
            VALUES (?, ?, ?, ?)
            """;

    private static final String UPDATE_METRICS_SQL = """
            INSERT INTO eqima_normalizer_metrics (metric_date, source_instance, event_type, event_count, updated_at)
            VALUES (CURRENT_DATE, ?, ?, 1, NOW())
            ON CONFLICT (metric_date, source_instance, event_type)
            DO UPDATE SET event_count = eqima_normalizer_metrics.event_count + 1,
                          updated_at  = NOW()
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final RowMapper<CanonicalEvent> eventRowMapper;

    public EventRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        // RowMapper is initialized in the constructor so objectMapper is guaranteed non-null
        this.eventRowMapper = (rs, rowNum) -> {
            Map<String, Object> fields = null;
            try {
                // PostgreSQL JDBC returns jsonb as a plain String via rs.getString()
                String fieldsJson = rs.getString("fields");
                if (fieldsJson != null) {
                    fields = objectMapper.readValue(fieldsJson, new TypeReference<>() {});
                }
            } catch (Exception e) {
                log.warn("Could not deserialize fields JSONB: {}", e.getMessage());
            }
            return new CanonicalEvent(
                    UUID.fromString(rs.getString("id")),
                    rs.getString("idempotence_key"),
                    rs.getTimestamp("event_timestamp").toInstant(),
                    rs.getLong("event_timestamp_ns"),
                    rs.getString("source_instance"),
                    rs.getString("fluent_bit_tag"),
                    EventType.valueOf(rs.getString("event_type")),
                    LogSource.valueOf(rs.getString("log_source")),
                    rs.getString("stream"),
                    rs.getString("raw_log"),
                    fields,
                    rs.getTimestamp("created_at").toInstant()
            );
        };
    }

    /**
     * Inserts the event into {@code eqima_events}.
     * Returns {@code true} if the row was inserted, {@code false} if it was a duplicate.
     */
    public boolean save(CanonicalEvent event) {
        String fieldsJson = toJson(event.fields());
        int rows = jdbc.update(INSERT_SQL,
                event.id(),
                event.idempotenceKey(),
                Timestamp.from(event.eventTimestamp()),
                event.eventTimestampNs(),
                event.sourceInstance(),
                event.fluentBitTag(),
                event.eventType().name(),
                event.logSource().name(),
                event.stream(),
                event.rawLog(),
                fieldsJson,
                Timestamp.from(event.createdAt())
        );
        return rows > 0;
    }

    /**
     * Records a line that could not be parsed.
     */
    public void saveParseError(String filePath, String rawLine, String errorMessage) {
        jdbc.update(INSERT_PARSE_ERROR_SQL, filePath, rawLine, errorMessage, Timestamp.from(Instant.now()));
    }

    /**
     * Increments the daily metric counter for a given source + event type.
     */
    public void incrementMetric(String sourceInstance, EventType eventType) {
        jdbc.update(UPDATE_METRICS_SQL, sourceInstance, eventType.name());
    }

    /**
     * Counts total events matching the given filters.
     */
    public long count(EventFilter filter) {
        QueryParts qp = buildWhere(filter);
        String sql = "SELECT COUNT(*) FROM eqima_events WHERE " + qp.whereSql();
        Long result = jdbc.queryForObject(sql, Long.class, qp.params().toArray());
        return result != null ? result : 0;
    }

    /**
     * Returns a page of events matching the given filters, ordered by event_timestamp DESC.
     */
    public List<CanonicalEvent> findAll(EventFilter filter, int limit, long offsetRows) {
        QueryParts qp = buildWhere(filter);
        String sql = "SELECT * FROM eqima_events WHERE " + qp.whereSql()
                + " ORDER BY event_timestamp DESC LIMIT ? OFFSET ?";

        List<Object> params = new ArrayList<>(qp.params());
        params.add(limit);
        params.add(offsetRows);

        return jdbc.query(sql, eventRowMapper, params.toArray());
    }

    private QueryParts buildWhere(EventFilter filter) {
        StringBuilder where = new StringBuilder("1=1");
        List<Object> params = new ArrayList<>();

        if (filter.eventType() != null) {
            where.append(" AND event_type = ?");
            params.add(filter.eventType().name());
        }
        if (filter.logSource() != null) {
            where.append(" AND log_source = ?");
            params.add(filter.logSource().name());
        }
        if (filter.sourceInstance() != null) {
            where.append(" AND source_instance = ?");
            params.add(filter.sourceInstance());
        }
        if (filter.since() != null) {
            where.append(" AND event_timestamp >= ?");
            params.add(Timestamp.from(filter.since()));
        }
        if (filter.until() != null) {
            where.append(" AND event_timestamp <= ?");
            params.add(Timestamp.from(filter.until()));
        }

        return new QueryParts(where.toString(), params);
    }

    private String toJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map != null ? map : Map.of());
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize fields to JSON: {}", e.getMessage());
            return "{}";
        }
    }

    private record QueryParts(String whereSql, List<Object> params) {}

    /**
     * Filter parameters for event queries. All fields are optional (null = no filter).
     */
    public record EventFilter(
            EventType eventType,
            LogSource logSource,
            String sourceInstance,
            Instant since,
            Instant until
    ) {
        public static EventFilter empty() {
            return new EventFilter(null, null, null, null, null);
        }
    }
}
package com.eqima.normalizer.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Normalized representation of a single log event collected by Fluent Bit.
 *
 * <p>The idempotence key is a SHA-256 hex digest of
 * {@code sourceInstance + "|" + eventTimestampNs + "|" + rawLine},
 * guaranteeing exactly-once insertion across restarts.
 *
 * <p>The {@code fields} map holds all type-specific parsed fields
 * (e.g. remote_addr, method, status for HTTP events) and is stored as JSONB in PostgreSQL.
 */
public record CanonicalEvent(
        UUID id,
        String idempotenceKey,
        Instant eventTimestamp,
        long eventTimestampNs,
        String sourceInstance,
        String fluentBitTag,
        EventType eventType,
        LogSource logSource,
        String stream,
        String rawLog,
        Map<String, Object> fields,
        Instant createdAt
) {

    /** Convenience: true when this event represents a blocked HTTP request. */
    public boolean isBlocked() {
        return eventType == EventType.HTTP_BLOCK;
    }

    /** Convenience: true when this event represents a ModSecurity alert. */
    public boolean isModSecAlert() {
        return eventType == EventType.MODSEC_ALERT;
    }
}
package com.eqima.normalizer.parser;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Parses the outer Fluent Bit {@code file} plugin line format into a {@link FluentBitLine}.
 *
 * <p>Input format:
 * <pre>TAG: [FLOAT, {"log":"...","stream":"stdout|stderr","time":"ISO8601Z"}]</pre>
 *
 * <p>Parsing is strict but tolerant of:
 * <ul>
 *   <li>Trailing whitespace / newlines on the outer line</li>
 *   <li>Trailing {@code \n} inside the {@code log} field value</li>
 *   <li>ISO 8601 timestamps with nanosecond precision (9 decimal digits)</li>
 * </ul>
 */
@Component
public class FluentBitLineParser {

    private final ObjectMapper objectMapper;

    public FluentBitLineParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Parses a single Fluent Bit output line.
     *
     * @param rawLine The raw line as read from the file (may contain a trailing newline).
     * @return A {@link FluentBitLine} if parsing succeeded, {@link Optional#empty()} otherwise.
     */
    public Optional<FluentBitLine> parse(String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return Optional.empty();
        }

        String line = rawLine.strip();

        // Split on first occurrence of ": [" to separate TAG from body
        int sepIdx = line.indexOf(": [");
        if (sepIdx < 1) {
            return Optional.empty();
        }

        String tag = line.substring(0, sepIdx).strip();
        // body = "FLOAT, {JSON_OBJECT}]"
        String body = line.substring(sepIdx + 3);

        // Find ", {" to split the Fluent Bit float timestamp from the JSON record
        int jsonStartIdx = body.indexOf(", {");
        if (jsonStartIdx < 0) {
            return Optional.empty();
        }

        String fluentBitTs = body.substring(0, jsonStartIdx).strip();

        // Extract the JSON object: from "{" to the last "}"
        String jsonPart = body.substring(jsonStartIdx + 2).strip(); // starts with "{"
        if (jsonPart.endsWith("]")) {
            jsonPart = jsonPart.substring(0, jsonPart.length() - 1).strip();
        }
        if (!jsonPart.startsWith("{") || !jsonPart.endsWith("}")) {
            return Optional.empty();
        }

        Map<String, Object> record;
        try {
            record = objectMapper.readValue(jsonPart, new TypeReference<>() {});
        } catch (Exception e) {
            return Optional.empty();
        }

        String logField = extractString(record, "log");
        String stream   = extractString(record, "stream");
        String timeStr  = extractString(record, "time");

        if (logField == null || stream == null || timeStr == null) {
            return Optional.empty();
        }

        // Strip trailing newline from log field (Docker JSON always appends \n)
        String logLine = logField.endsWith("\n")
                ? logField.substring(0, logField.length() - 1)
                : logField;

        Instant eventTimestamp;
        try {
            // Instant.parse handles ISO 8601 with 0–9 nanosecond decimal digits
            eventTimestamp = Instant.parse(timeStr);
        } catch (Exception e) {
            return Optional.empty();
        }

        long eventTimestampNs = eventTimestamp.getEpochSecond() * 1_000_000_000L
                + eventTimestamp.getNano();

        return Optional.of(new FluentBitLine(
                rawLine,
                tag,
                fluentBitTs,
                logLine,
                stream,
                eventTimestamp,
                eventTimestampNs
        ));
    }

    private String extractString(Map<String, Object> map, String key) {
        Object v = map.get(key);
        return v instanceof String s ? s : null;
    }
}
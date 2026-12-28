package com.eqima.normalizer.parser;

import com.eqima.normalizer.model.EventType;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses Nginx/BunkerWeb error log lines (stderr, tag {@code bw.preprod.error}).
 *
 * <p>Nginx error log format:
 * <pre>
 * YYYY/MM/DD HH:MM:SS [LEVEL] PID#TID: *CONN_ID MESSAGE
 * </pre>
 *
 * <p>The connection ID ({@code *CONN_ID}) is optional — some lines (e.g. startup notices)
 * do not include it.
 *
 * <p>Example with connection ID:
 * <pre>
 * 2026/12/28 13:51:32 [notice] 415360#415360: *72481 [API] validated access from IP 10.20.31.5, ...
 * </pre>
 *
 * <p>Example without connection ID:
 * <pre>
 * 2026/12/28 13:51:32 [notice] 415360#415360: start worker processes
 * </pre>
 */
@Component
public class NginxErrorParser {

    // Groups: 1=nginx_time, 2=level, 3=pid, 4=tid, 5=conn_id (optional), 6=message
    private static final Pattern PATTERN = Pattern.compile(
            "^(\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}:\\d{2}) " +
            "\\[(\\w+)\\] " +
            "(\\d+)#(\\d+): " +
            "(?:\\*(\\d+) )?" +
            "(.+?)\\s*$"
    );

    /**
     * @param logLine The stripped log line (no trailing newline).
     * @return A parse result, or empty if the line does not match the Nginx error format.
     */
    public Optional<ParseResult> parse(String logLine) {
        Matcher m = PATTERN.matcher(logLine);
        if (!m.matches()) {
            return Optional.empty();
        }

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("nginx_time", m.group(1));
        fields.put("level",      m.group(2));
        fields.put("pid",        Long.parseLong(m.group(3)));
        fields.put("tid",        Long.parseLong(m.group(4)));

        String connIdStr = m.group(5);
        if (connIdStr != null) {
            fields.put("conn_id", Long.parseLong(connIdStr));
        }

        fields.put("message", m.group(6));

        return Optional.of(new ParseResult(EventType.NGINX_ERROR, fields));
    }

    public record ParseResult(EventType eventType, Map<String, Object> fields) {}
}
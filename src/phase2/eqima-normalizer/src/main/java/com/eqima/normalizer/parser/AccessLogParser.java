package com.eqima.normalizer.parser;

import com.eqima.normalizer.model.EventType;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses BunkerWeb access log lines (stdout, tag {@code bw.preprod.access}).
 *
 * <p>BunkerWeb 1.6.20 Nginx log format:
 * <pre>
 * VHOST REMOTE_ADDR - REQUEST_ID - [DATE] "METHOD PATH PROTO" STATUS BYTES "REFERER" "UA"
 * </pre>
 *
 * <p>Example:
 * <pre>
 * bwapi 10.20.31.5 - a1b2c3d4 - [28/Dec/2026:13:51:32 +0000] "GET /health HTTP/1.1" 200 43 "-" "curl/7.88"
 * </pre>
 *
 * <p>HTTP status 444 (Nginx: connection closed without response) is classified as
 * {@link EventType#HTTP_BLOCK}.
 */
@Component
public class AccessLogParser {

    // Groups: 1=vhost, 2=remote_addr, 3=request_id, 4=access_time,
    //         5=method, 6=path, 7=protocol, 8=status, 9=body_bytes,
    //         10=referer, 11=user_agent
    private static final Pattern PATTERN = Pattern.compile(
            "^(\\S+) ([0-9a-f.:]+) - ([a-f0-9]+) - " +
            "\\[([^\\]]+)\\] " +
            "\"(\\S+) (\\S+) (HTTP/[^\"\\s]+)\" " +
            "(\\d+) (\\d+) " +
            "\"([^\"]*)\" \"([^\"]*)\"\\s*$"
    );

    /**
     * @param logLine The stripped log line (no trailing newline).
     * @return A parse result, or empty if the line does not match the access log format.
     */
    public Optional<ParseResult> parse(String logLine) {
        Matcher m = PATTERN.matcher(logLine);
        if (!m.matches()) {
            return Optional.empty();
        }

        int status = Integer.parseInt(m.group(8));
        int bodyBytes = Integer.parseInt(m.group(9));

        // Determine event type
        // 444 = Nginx silent close (blocked without response), treat as block
        EventType eventType = (status >= 400 || status == 444)
                ? EventType.HTTP_BLOCK
                : EventType.HTTP_REQUEST;

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("vhost",        m.group(1));
        fields.put("remote_addr",  m.group(2));
        fields.put("request_id",   m.group(3));
        fields.put("access_time",  m.group(4));
        fields.put("method",       m.group(5));
        fields.put("path",         m.group(6));
        fields.put("protocol",     m.group(7));
        fields.put("status",       status);
        fields.put("body_bytes",   bodyBytes);
        // Normalize "-" to null for referer/UA
        String referer   = "-".equals(m.group(10)) ? null : m.group(10);
        String userAgent = "-".equals(m.group(11)) ? null : m.group(11);
        fields.put("referer",      referer);
        fields.put("user_agent",   userAgent);

        return Optional.of(new ParseResult(eventType, fields));
    }

    public record ParseResult(EventType eventType, Map<String, Object> fields) {}
}
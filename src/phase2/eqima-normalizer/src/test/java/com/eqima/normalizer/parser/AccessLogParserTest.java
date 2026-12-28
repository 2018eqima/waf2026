package com.eqima.normalizer.parser;

import com.eqima.normalizer.model.EventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link AccessLogParser}.
 */
class AccessLogParserTest {

    private AccessLogParser parser;

    @BeforeEach
    void setUp() {
        parser = new AccessLogParser();
    }

    @Test
    @DisplayName("Parses a standard 200 OK access log line")
    void parseNormalRequest() {
        String line = "bwapi 10.20.31.5 - a1b2c3d4 - [28/Dec/2026:13:51:32 +0000] " +
                "\"GET /health HTTP/1.1\" 200 43 \"-\" \"curl/7.88\"";

        Optional<AccessLogParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        AccessLogParser.ParseResult r = result.get();
        assertThat(r.eventType()).isEqualTo(EventType.HTTP_REQUEST);
        assertThat(r.fields()).containsEntry("vhost", "bwapi");
        assertThat(r.fields()).containsEntry("remote_addr", "10.20.31.5");
        assertThat(r.fields()).containsEntry("request_id", "a1b2c3d4");
        assertThat(r.fields()).containsEntry("method", "GET");
        assertThat(r.fields()).containsEntry("path", "/health");
        assertThat(r.fields()).containsEntry("protocol", "HTTP/1.1");
        assertThat(r.fields()).containsEntry("status", 200);
        assertThat(r.fields()).containsEntry("body_bytes", 43);
        assertThat(r.fields()).containsEntry("referer", null);  // "-" normalized to null
        assertThat(r.fields()).containsEntry("user_agent", "curl/7.88");
    }

    @Test
    @DisplayName("Classifies 403 as HTTP_BLOCK")
    void parse403AsBlock() {
        String line = "app.example.com 192.168.1.1 - deadbeef - [28/Dec/2026:14:00:00 +0000] " +
                "\"POST /admin HTTP/1.1\" 403 0 \"-\" \"python-requests/2.28\"";

        Optional<AccessLogParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().eventType()).isEqualTo(EventType.HTTP_BLOCK);
        assertThat(result.get().fields()).containsEntry("status", 403);
    }

    @Test
    @DisplayName("Classifies HTTP 444 (Nginx silent close) as HTTP_BLOCK")
    void parse444AsBlock() {
        String line = "app.example.com 10.0.0.1 - cafe1234 - [28/Dec/2026:14:00:01 +0000] " +
                "\"GET /malicious HTTP/1.1\" 444 0 \"-\" \"scanner/1.0\"";

        Optional<AccessLogParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().eventType()).isEqualTo(EventType.HTTP_BLOCK);
        assertThat(result.get().fields()).containsEntry("status", 444);
        assertThat(result.get().fields()).containsEntry("body_bytes", 0);
    }

    @Test
    @DisplayName("Classifies 500 as HTTP_BLOCK")
    void parse500AsBlock() {
        String line = "api.example.com 172.16.0.1 - ff001122 - [28/Dec/2026:14:00:02 +0000] " +
                "\"GET /api/data HTTP/1.1\" 500 1234 \"https://example.com\" \"Mozilla/5.0\"";

        Optional<AccessLogParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().eventType()).isEqualTo(EventType.HTTP_BLOCK);
    }

    @Test
    @DisplayName("Classifies 301 as HTTP_REQUEST (redirect, not a block)")
    void parse301AsRequest() {
        String line = "app.example.com 10.1.2.3 - aabb1234 - [28/Dec/2026:14:00:03 +0000] " +
                "\"GET /old HTTP/1.1\" 301 0 \"-\" \"Mozilla/5.0\"";

        Optional<AccessLogParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().eventType()).isEqualTo(EventType.HTTP_REQUEST);
    }

    @Test
    @DisplayName("Parses IPv6 remote_addr")
    void parseIPv6RemoteAddr() {
        String line = "app.example.com 2001:db8::1 - aabbccdd - [28/Dec/2026:14:00:04 +0000] " +
                "\"GET / HTTP/2.0\" 200 512 \"-\" \"Firefox/120\"";

        Optional<AccessLogParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().fields()).containsEntry("remote_addr", "2001:db8::1");
        assertThat(result.get().fields()).containsEntry("protocol", "HTTP/2.0");
    }

    @Test
    @DisplayName("Returns empty for a ModSecurity stderr line")
    void returnsEmptyForModSecLine() {
        String line = "ModSecurity: Access denied with code 403 (phase 2). Pattern match...";
        assertThat(parser.parse(line)).isEmpty();
    }

    @Test
    @DisplayName("Returns empty for nginx error format")
    void returnsEmptyForNginxError() {
        String line = "2026/12/28 13:51:32 [notice] 415360#415360: *72481 start worker processes";
        assertThat(parser.parse(line)).isEmpty();
    }

    @Test
    @DisplayName("User-agent with spaces is captured correctly")
    void userAgentWithSpaces() {
        String line = "bwapi 10.20.31.5 - a1b2c3d4 - [28/Dec/2026:13:51:32 +0000] " +
                "\"GET /path HTTP/1.1\" 200 100 \"-\" \"Mozilla/5.0 (Windows NT 10.0; Win64; x64)\"";

        Optional<AccessLogParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().fields()).containsEntry("user_agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
    }
}
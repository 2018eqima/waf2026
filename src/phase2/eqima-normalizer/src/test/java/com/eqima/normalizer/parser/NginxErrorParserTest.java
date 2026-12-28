package com.eqima.normalizer.parser;

import com.eqima.normalizer.model.EventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link NginxErrorParser}.
 */
class NginxErrorParserTest {

    private NginxErrorParser parser;

    @BeforeEach
    void setUp() {
        parser = new NginxErrorParser();
    }

    @Test
    @DisplayName("Parses a nginx notice line with connection ID")
    void parseNoticeWithConnId() {
        String line = "2026/12/28 13:51:32 [notice] 415360#415360: *72481 " +
                "[API] validated access from IP 10.20.31.5, client: 10.20.31.5, " +
                "server: bwapi, request: \"GET /health HTTP/1.1\", host: \"bwapi\"";

        Optional<NginxErrorParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        NginxErrorParser.ParseResult r = result.get();
        assertThat(r.eventType()).isEqualTo(EventType.NGINX_ERROR);
        assertThat(r.fields()).containsEntry("nginx_time", "2026/12/28 13:51:32");
        assertThat(r.fields()).containsEntry("level", "notice");
        assertThat(r.fields()).containsEntry("pid", 415360L);
        assertThat(r.fields()).containsEntry("tid", 415360L);
        assertThat(r.fields()).containsEntry("conn_id", 72481L);
        assertThat(r.fields().get("message").toString()).contains("[API] validated access");
    }

    @Test
    @DisplayName("Parses a nginx error line without connection ID")
    void parseErrorWithoutConnId() {
        String line = "2026/12/28 13:51:30 [notice] 415360#415360: start worker processes";

        Optional<NginxErrorParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().fields()).containsEntry("level", "notice");
        assertThat(result.get().fields()).doesNotContainKey("conn_id");
        assertThat(result.get().fields()).containsEntry("message", "start worker processes");
    }

    @Test
    @DisplayName("Parses nginx [error] level line")
    void parseErrorLevel() {
        String line = "2026/12/28 14:00:00 [error] 415360#415360: *99999 " +
                "connect() failed (111: Connection refused) while connecting to upstream";

        Optional<NginxErrorParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().fields()).containsEntry("level", "error");
        assertThat(result.get().fields()).containsEntry("conn_id", 99999L);
    }

    @Test
    @DisplayName("Returns empty for access log format")
    void returnsEmptyForAccessLog() {
        String line = "bwapi 10.20.31.5 - a1b2c3d4 - [28/Dec/2026:13:51:32 +0000] " +
                "\"GET /health HTTP/1.1\" 200 43 \"-\" \"curl/7.88\"";
        assertThat(parser.parse(line)).isEmpty();
    }

    @Test
    @DisplayName("Returns empty for ModSec inline alert")
    void returnsEmptyForModSec() {
        String line = "ModSecurity: Access denied with code 403 (phase 2). Pattern match...";
        assertThat(parser.parse(line)).isEmpty();
    }
}
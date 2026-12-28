package com.eqima.normalizer.parser;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link FluentBitLineParser}.
 * No Spring context — exercises the parser with real production samples.
 */
class FluentBitLineParserTest {

    private FluentBitLineParser parser;

    @BeforeEach
    void setUp() {
        parser = new FluentBitLineParser(new ObjectMapper());
    }

    @Test
    @DisplayName("Parses a real bw.preprod.access line correctly")
    void parseAccessLine() {
        String line = "bw.preprod.access: [1798465892.858239453, " +
                "{\"log\":\"bwapi 10.20.31.5 - a1b2c3d4 - " +
                "[28/Dec/2026:13:51:32 +0000] \\\"GET /health HTTP/1.1\\\" 200 43 \\\"-\\\" \\\"bwapi\\\"\\n\"," +
                "\"stream\":\"stdout\"," +
                "\"time\":\"2026-12-28T13:51:32.858239453Z\"}]";

        Optional<FluentBitLine> result = parser.parse(line);

        assertThat(result).isPresent();
        FluentBitLine fb = result.get();
        assertThat(fb.tag()).isEqualTo("bw.preprod.access");
        assertThat(fb.fluentBitTs()).isEqualTo("1798465892.858239453");
        assertThat(fb.stream()).isEqualTo("stdout");
        assertThat(fb.logLine()).doesNotEndWith("\n");
        assertThat(fb.logLine()).startsWith("bwapi 10.20.31.5");
        assertThat(fb.eventTimestamp()).isEqualTo(Instant.parse("2026-12-28T13:51:32.858239453Z"));
        assertThat(fb.eventTimestampNs()).isEqualTo(
                Instant.parse("2026-12-28T13:51:32.858239453Z").getEpochSecond() * 1_000_000_000L
                        + Instant.parse("2026-12-28T13:51:32.858239453Z").getNano()
        );
    }

    @Test
    @DisplayName("Parses a bw.preprod.error (nginx notice) line correctly")
    void parseErrorLine() {
        String line = "bw.preprod.error: [1798465892.856943793, " +
                "{\"log\":\"2026/12/28 13:51:32 [notice] 415360#415360: *72481 " +
                "[API] validated access from IP 10.20.31.5, client: 10.20.31.5, " +
                "server: bwapi, request: \\\"GET /health HTTP/1.1\\\", host: \\\"bwapi\\\"\\n\"," +
                "\"stream\":\"stderr\"," +
                "\"time\":\"2026-12-28T13:51:32.856943793Z\"}]";

        Optional<FluentBitLine> result = parser.parse(line);

        assertThat(result).isPresent();
        FluentBitLine fb = result.get();
        assertThat(fb.tag()).isEqualTo("bw.preprod.error");
        assertThat(fb.stream()).isEqualTo("stderr");
        assertThat(fb.eventTimestamp()).isEqualTo(Instant.parse("2026-12-28T13:51:32.856943793Z"));
    }

    @Test
    @DisplayName("Parses a bw.preprod.modsec audit boundary line")
    void parseModSecBoundary() {
        String line = "bw.preprod.modsec: [1798465900.000000000, " +
                "{\"log\":\"--abc12345--A--\\n\"," +
                "\"stream\":\"stderr\"," +
                "\"time\":\"2026-12-28T13:51:40.000000000Z\"}]";

        Optional<FluentBitLine> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().tag()).isEqualTo("bw.preprod.modsec");
        assertThat(result.get().logLine()).isEqualTo("--abc12345--A--");
    }

    @Test
    @DisplayName("Returns empty for null input")
    void returnsEmptyForNull() {
        assertThat(parser.parse(null)).isEmpty();
    }

    @Test
    @DisplayName("Returns empty for blank line")
    void returnsEmptyForBlank() {
        assertThat(parser.parse("   ")).isEmpty();
    }

    @Test
    @DisplayName("Returns empty for malformed line without ': ['")
    void returnsEmptyForMalformed() {
        assertThat(parser.parse("not a fluent bit line")).isEmpty();
    }

    @Test
    @DisplayName("Returns empty when JSON record is missing 'log' field")
    void returnsEmptyWhenLogFieldMissing() {
        String line = "bw.preprod.other: [1234567890.123, " +
                "{\"stream\":\"stdout\",\"time\":\"2026-12-28T00:00:00.000000000Z\"}]";
        assertThat(parser.parse(line)).isEmpty();
    }

    @Test
    @DisplayName("Strips trailing newline from log field")
    void stripsTrailingNewlineFromLogField() {
        String line = "bw.preprod.other: [1798465892.000000000, " +
                "{\"log\":\"some startup message\\n\"," +
                "\"stream\":\"stdout\"," +
                "\"time\":\"2026-12-28T13:51:32.000000000Z\"}]";

        Optional<FluentBitLine> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().logLine()).isEqualTo("some startup message");
    }

    @Test
    @DisplayName("rawLine is preserved verbatim")
    void rawLinePreservedVerbatim() {
        String line = "bw.preprod.access: [1798465892.858239453, " +
                "{\"log\":\"bwapi 10.20.31.5 - a1b2c3d4 - " +
                "[28/Dec/2026:13:51:32 +0000] \\\"GET /health HTTP/1.1\\\" 200 43 \\\"-\\\" \\\"bwapi\\\"\\n\"," +
                "\"stream\":\"stdout\"," +
                "\"time\":\"2026-12-28T13:51:32.858239453Z\"}]";

        Optional<FluentBitLine> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().rawLine()).isEqualTo(line);
    }
}
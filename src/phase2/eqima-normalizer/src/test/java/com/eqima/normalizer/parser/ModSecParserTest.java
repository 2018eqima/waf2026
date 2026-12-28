package com.eqima.normalizer.parser;

import com.eqima.normalizer.model.EventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link ModSecParser}.
 */
class ModSecParserTest {

    private ModSecParser parser;

    @BeforeEach
    void setUp() {
        parser = new ModSecParser();
    }

    // ── Audit boundary tests ──────────────────────────────────────────────────

    @Test
    @DisplayName("Parses audit boundary section A (header)")
    void parseAuditBoundaryA() {
        Optional<ModSecParser.ParseResult> result = parser.parse("--abc12345--A--");

        assertThat(result).isPresent();
        assertThat(result.get().eventType()).isEqualTo(EventType.MODSEC_AUDIT_PART);
        assertThat(result.get().fields()).containsEntry("audit_id", "abc12345");
        assertThat(result.get().fields()).containsEntry("section", "A");
    }

    @Test
    @DisplayName("Parses audit boundary section Z (final boundary)")
    void parseAuditBoundaryZ() {
        Optional<ModSecParser.ParseResult> result = parser.parse("--deadbeef--Z--");

        assertThat(result).isPresent();
        assertThat(result.get().eventType()).isEqualTo(EventType.MODSEC_AUDIT_PART);
        assertThat(result.get().fields()).containsEntry("section", "Z");
    }

    @Test
    @DisplayName("Parses audit boundary with longer hex ID")
    void parseAuditBoundaryLongHex() {
        Optional<ModSecParser.ParseResult> result = parser.parse("--fa4817f146df1e5e--H--");

        assertThat(result).isPresent();
        assertThat(result.get().fields()).containsEntry("audit_id", "fa4817f146df1e5e");
        assertThat(result.get().fields()).containsEntry("section", "H");
    }

    // ── Inline alert tests ────────────────────────────────────────────────────

    @Test
    @DisplayName("Parses a full inline ModSecurity alert with all extractable fields")
    void parseFullInlineAlert() {
        String line = "ModSecurity: Access denied with code 403 (phase 2). " +
                "Pattern match \"injection\" at ARGS. " +
                "[id \"930100\"] [msg \"SQL Injection\"] " +
                "[uri \"/login\"] [unique_id \"YpXz123abc\"]";

        Optional<ModSecParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        ModSecParser.ParseResult r = result.get();
        assertThat(r.eventType()).isEqualTo(EventType.MODSEC_ALERT);
        assertThat(r.fields()).containsEntry("status_code", 403);
        assertThat(r.fields()).containsEntry("phase", 2);
        assertThat(r.fields()).containsEntry("rule_id", "930100");
        assertThat(r.fields()).containsEntry("uri", "/login");
        assertThat(r.fields()).containsEntry("unique_id", "YpXz123abc");
        assertThat(r.fields().get("message").toString()).contains("Pattern match");
    }

    @Test
    @DisplayName("Parses inline alert without optional fields")
    void parseMinimalInlineAlert() {
        String line = "ModSecurity: Warning. Pattern match at REQUEST_HEADERS.";

        Optional<ModSecParser.ParseResult> result = parser.parse(line);

        assertThat(result).isPresent();
        assertThat(result.get().eventType()).isEqualTo(EventType.MODSEC_ALERT);
        assertThat(result.get().fields()).containsKey("message");
        assertThat(result.get().fields()).doesNotContainKey("status_code");
        assertThat(result.get().fields()).doesNotContainKey("rule_id");
    }

    @Test
    @DisplayName("Returns empty for nginx error format")
    void returnsEmptyForNginxError() {
        String line = "2026/12/28 13:51:32 [notice] 415360#415360: *72481 start worker";
        assertThat(parser.parse(line)).isEmpty();
    }

    @Test
    @DisplayName("Returns empty for access log format")
    void returnsEmptyForAccessLog() {
        String line = "bwapi 10.20.31.5 - a1b2c3d4 - [28/Dec/2026:13:51:32 +0000] " +
                "\"GET /health HTTP/1.1\" 200 43 \"-\" \"curl\"";
        assertThat(parser.parse(line)).isEmpty();
    }

    @Test
    @DisplayName("Audit boundary does not match without proper -- delimiters")
    void invalidBoundaryNotParsed() {
        // Missing section letter
        assertThat(parser.parse("--abc12345----")).isEmpty();
        // Not hex
        assertThat(parser.parse("--GHIJKLMN--A--")).isEmpty();
    }
}
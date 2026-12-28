package com.eqima.normalizer.service;

import com.eqima.normalizer.config.NormalizerProperties;
import com.eqima.normalizer.model.CanonicalEvent;
import com.eqima.normalizer.model.EventType;
import com.eqima.normalizer.model.LogSource;
import com.eqima.normalizer.parser.*;
import com.eqima.normalizer.repository.EventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link NormalizerService}.
 *
 * Uses real parsers and a mocked {@link EventRepository}.
 * Covers the full routing and classification pipeline without a database.
 */
@ExtendWith(MockitoExtension.class)
class NormalizerServiceTest {

    @Mock
    private EventRepository eventRepository;

    private NormalizerService service;

    // Real production samples
    private static final String ACCESS_LINE_200 =
            "bw.preprod.access: [1798465892.858239453, " +
            "{\"log\":\"bwapi 10.20.31.5 - a1b2c3d4 - [28/Dec/2026:13:51:32 +0000] " +
            "\\\"GET /health HTTP/1.1\\\" 200 43 \\\"-\\\" \\\"bwapi\\\"\\n\"," +
            "\"stream\":\"stdout\",\"time\":\"2026-12-28T13:51:32.858239453Z\"}]";

    private static final String ACCESS_LINE_403 =
            "bw.preprod.access: [1798465893.000000000, " +
            "{\"log\":\"app.example.com 192.168.1.1 - deadbeef - [28/Dec/2026:13:51:33 +0000] " +
            "\\\"POST /admin HTTP/1.1\\\" 403 0 \\\"-\\\" \\\"scanner/1.0\\\"\\n\"," +
            "\"stream\":\"stdout\",\"time\":\"2026-12-28T13:51:33.000000000Z\"}]";

    private static final String ACCESS_LINE_444 =
            "bw.preprod.access: [1798465894.000000000, " +
            "{\"log\":\"app.example.com 10.0.0.1 - cafe1234 - [28/Dec/2026:13:51:34 +0000] " +
            "\\\"GET /evil HTTP/1.1\\\" 444 0 \\\"-\\\" \\\"curl/7.88\\\"\\n\"," +
            "\"stream\":\"stdout\",\"time\":\"2026-12-28T13:51:34.000000000Z\"}]";

    private static final String ERROR_LINE =
            "bw.preprod.error: [1798465892.856943793, " +
            "{\"log\":\"2026/12/28 13:51:32 [notice] 415360#415360: *72481 " +
            "[API] validated access from IP 10.20.31.5\\n\"," +
            "\"stream\":\"stderr\",\"time\":\"2026-12-28T13:51:32.856943793Z\"}]";

    private static final String MODSEC_ALERT_LINE =
            "bw.preprod.modsec: [1798465895.000000000, " +
            "{\"log\":\"ModSecurity: Access denied with code 403 (phase 2). " +
            "Pattern match at ARGS. [id \\\"930100\\\"] [uri \\\"/login\\\"]\\n\"," +
            "\"stream\":\"stderr\",\"time\":\"2026-12-28T13:51:35.000000000Z\"}]";

    private static final String MODSEC_AUDIT_LINE =
            "bw.preprod.modsec: [1798465896.000000000, " +
            "{\"log\":\"--abc12345--A--\\n\"," +
            "\"stream\":\"stderr\",\"time\":\"2026-12-28T13:51:36.000000000Z\"}]";

    private static final String OTHER_LINE =
            "bw.preprod.other: [1798465897.000000000, " +
            "{\"log\":\"[INFO] BunkerWeb 1.6.20 loaded\\n\"," +
            "\"stream\":\"stdout\",\"time\":\"2026-12-28T13:51:37.000000000Z\"}]";

    @BeforeEach
    void setUp() {
        NormalizerProperties props = new NormalizerProperties(
                "bunkerweb-preprod", 1000L, 500,
                List.of(
                        new NormalizerProperties.WatchedFile("/var/log/eqima/access.json", "bw.preprod.access", LogSource.BUNKERWEB_PREPROD),
                        new NormalizerProperties.WatchedFile("/var/log/eqima/error.json",  "bw.preprod.error",  LogSource.BUNKERWEB_PREPROD),
                        new NormalizerProperties.WatchedFile("/var/log/eqima/modsec.json", "bw.preprod.modsec", LogSource.BUNKERWEB_PREPROD),
                        new NormalizerProperties.WatchedFile("/var/log/eqima/other.json",  "bw.preprod.other",  LogSource.BUNKERWEB_PREPROD)
                )
        );
        ObjectMapper objectMapper = new ObjectMapper();
        service = new NormalizerService(
                new FluentBitLineParser(objectMapper),
                new AccessLogParser(),
                new NginxErrorParser(),
                new ModSecParser(),
                new OtherLogParser(),
                eventRepository,
                props,
                new SimpleMeterRegistry()
        );
        // lenient: some tests (error paths) do not reach save() — that is intentional
        lenient().when(eventRepository.save(any())).thenReturn(true);
    }

    // ── Routing and classification ────────────────────────────────────────────

    @Test
    @DisplayName("Access log 200 → HTTP_REQUEST, source BUNKERWEB_PREPROD")
    void processAccessLine_200_classifiesAsHttpRequest() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);

        CanonicalEvent event = captureEvent();
        assertThat(event.eventType()).isEqualTo(EventType.HTTP_REQUEST);
        assertThat(event.logSource()).isEqualTo(LogSource.BUNKERWEB_PREPROD);
        assertThat(event.fluentBitTag()).isEqualTo("bw.preprod.access");
        assertThat(event.stream()).isEqualTo("stdout");
        assertThat(event.fields()).containsEntry("status", 200);
        assertThat(event.fields()).containsEntry("method", "GET");
        assertThat(event.fields()).containsEntry("vhost", "bwapi");
    }

    @Test
    @DisplayName("Access log 403 → HTTP_BLOCK")
    void processAccessLine_403_classifiesAsHttpBlock() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_403);

        assertThat(captureEvent().eventType()).isEqualTo(EventType.HTTP_BLOCK);
    }

    @Test
    @DisplayName("Access log 444 (Nginx silent close) → HTTP_BLOCK")
    void processAccessLine_444_classifiesAsHttpBlock() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_444);

        CanonicalEvent event = captureEvent();
        assertThat(event.eventType()).isEqualTo(EventType.HTTP_BLOCK);
        assertThat(event.fields()).containsEntry("status", 444);
    }

    @Test
    @DisplayName("Error log line → NGINX_ERROR")
    void processErrorLine_classifiesAsNginxError() {
        service.processLine("/var/log/eqima/error.json", ERROR_LINE);

        CanonicalEvent event = captureEvent();
        assertThat(event.eventType()).isEqualTo(EventType.NGINX_ERROR);
        assertThat(event.stream()).isEqualTo("stderr");
        assertThat(event.fields()).containsEntry("level", "notice");
    }

    @Test
    @DisplayName("ModSec inline alert → MODSEC_ALERT with parsed fields")
    void processModSecAlert_classifiesAsModSecAlert() {
        service.processLine("/var/log/eqima/modsec.json", MODSEC_ALERT_LINE);

        CanonicalEvent event = captureEvent();
        assertThat(event.eventType()).isEqualTo(EventType.MODSEC_ALERT);
        assertThat(event.fields()).containsEntry("rule_id", "930100");
        assertThat(event.fields()).containsEntry("uri", "/login");
        assertThat(event.fields()).containsEntry("status_code", 403);
    }

    @Test
    @DisplayName("ModSec audit boundary → MODSEC_AUDIT_PART")
    void processModSecAudit_classifiesAsAuditPart() {
        service.processLine("/var/log/eqima/modsec.json", MODSEC_AUDIT_LINE);

        CanonicalEvent event = captureEvent();
        assertThat(event.eventType()).isEqualTo(EventType.MODSEC_AUDIT_PART);
        assertThat(event.fields()).containsEntry("section", "A");
        assertThat(event.fields()).containsEntry("audit_id", "abc12345");
    }

    @Test
    @DisplayName("Other stdout line → BUNKERWEB_LOG")
    void processOtherLine_classifiesAsBunkerweb() {
        service.processLine("/var/log/eqima/other.json", OTHER_LINE);

        assertThat(captureEvent().eventType()).isEqualTo(EventType.BUNKERWEB_LOG);
    }

    // ── Canonical event structure ─────────────────────────────────────────────

    @Test
    @DisplayName("CanonicalEvent has correct sourceInstance, tag and non-null id")
    void canonicalEvent_hasCorrectMetadata() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);

        CanonicalEvent event = captureEvent();
        assertThat(event.id()).isNotNull();
        assertThat(event.sourceInstance()).isEqualTo("bunkerweb-preprod");
        assertThat(event.fluentBitTag()).isEqualTo("bw.preprod.access");
        assertThat(event.createdAt()).isNotNull();
    }

    @Test
    @DisplayName("Idempotence key is a 64-character lowercase hex string (SHA-256)")
    void idempotenceKey_is64CharHex() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);

        String key = captureEvent().idempotenceKey();
        assertThat(key).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    @DisplayName("Two calls with the same line produce the same idempotence key")
    void sameLine_producesSameIdempotenceKey() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);

        ArgumentCaptor<CanonicalEvent> captor = ArgumentCaptor.forClass(CanonicalEvent.class);
        verify(eventRepository, times(2)).save(captor.capture());
        List<CanonicalEvent> events = captor.getAllValues();
        assertThat(events.get(0).idempotenceKey()).isEqualTo(events.get(1).idempotenceKey());
    }

    @Test
    @DisplayName("Two different lines produce different idempotence keys")
    void differentLines_produceDifferentKeys() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_403);

        ArgumentCaptor<CanonicalEvent> captor = ArgumentCaptor.forClass(CanonicalEvent.class);
        verify(eventRepository, times(2)).save(captor.capture());
        List<CanonicalEvent> events = captor.getAllValues();
        assertThat(events.get(0).idempotenceKey()).isNotEqualTo(events.get(1).idempotenceKey());
    }

    @Test
    @DisplayName("rawLog does not end with newline (stripped by FluentBitLineParser)")
    void rawLog_doesNotEndWithNewline() {
        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);

        assertThat(captureEvent().rawLog()).doesNotEndWith("\n");
    }

    // ── Error handling ────────────────────────────────────────────────────────

    @Test
    @DisplayName("Blank line is silently ignored — no save, no error logged")
    void blankLine_isIgnored() {
        service.processLine("/var/log/eqima/access.json", "   ");

        verify(eventRepository, never()).save(any());
        verify(eventRepository, never()).saveParseError(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Unparseable line triggers saveParseError, not save")
    void malformedLine_triggersSaveParseError() {
        service.processLine("/var/log/eqima/access.json", "not a fluent bit line\n");

        verify(eventRepository, never()).save(any());
        verify(eventRepository).saveParseError(
                eq("/var/log/eqima/access.json"),
                anyString(),
                anyString()
        );
    }

    @Test
    @DisplayName("When save() returns false (duplicate), incrementMetric is NOT called")
    void duplicate_doesNotIncrementMetric() {
        when(eventRepository.save(any())).thenReturn(false);

        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);

        verify(eventRepository, never()).incrementMetric(anyString(), any());
    }

    @Test
    @DisplayName("When save() returns true (new event), incrementMetric IS called")
    void newEvent_incrementsMetric() {
        when(eventRepository.save(any())).thenReturn(true);

        service.processLine("/var/log/eqima/access.json", ACCESS_LINE_200);

        verify(eventRepository).incrementMetric("bunkerweb-preprod", EventType.HTTP_REQUEST);
    }

    // ── Helper ───────────────────────────────────────────────────────────────

    private CanonicalEvent captureEvent() {
        ArgumentCaptor<CanonicalEvent> captor = ArgumentCaptor.forClass(CanonicalEvent.class);
        verify(eventRepository).save(captor.capture());
        return captor.getValue();
    }
}
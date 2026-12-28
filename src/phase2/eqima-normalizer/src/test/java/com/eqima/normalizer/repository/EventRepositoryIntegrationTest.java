package com.eqima.normalizer.repository;

import com.eqima.normalizer.model.CanonicalEvent;
import com.eqima.normalizer.model.EventType;
import com.eqima.normalizer.model.LogSource;
import com.eqima.normalizer.reader.FileWatcherService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link EventRepository} against a real PostgreSQL container.
 *
 * <p>Requires Docker. Run with:
 * <pre>mvn verify</pre>
 * or:
 * <pre>mvn test -Dgroups=integration</pre>
 *
 * <p>Skipped by default in {@code mvn test} (surefire excludes {@code @Tag("integration")}).
 *
 * <p>{@link FileWatcherService} is mocked to prevent it from trying to watch
 * {@code /var/log/eqima/} (which does not exist in the CI/test environment).
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class EventRepositoryIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private EventRepository eventRepository;

    // Prevent FileWatcherService from starting (watches /var/log/eqima/ which may not exist)
    @MockBean
    private FileWatcherService fileWatcherService;

    // ── save() ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("save() inserts a new event and returns true")
    void save_insertsNewEvent() {
        CanonicalEvent event = buildEvent(EventType.HTTP_REQUEST, "bwapi 10.0.0.1 - GET /health 200");

        boolean inserted = eventRepository.save(event);

        assertThat(inserted).isTrue();
    }

    @Test
    @DisplayName("save() with duplicate idempotence key returns false (ON CONFLICT DO NOTHING)")
    void save_duplicateIsIgnored() {
        CanonicalEvent event = buildEvent(EventType.HTTP_REQUEST, "duplicate-line");

        boolean first  = eventRepository.save(event);
        boolean second = eventRepository.save(event);  // exact same idempotence key

        assertThat(first).isTrue();
        assertThat(second).isFalse();
    }

    @Test
    @DisplayName("count() returns correct total for empty filter")
    void count_withEmptyFilter_returnsAll() {
        int n = 3;
        for (int i = 0; i < n; i++) {
            eventRepository.save(buildEvent(EventType.HTTP_REQUEST, "line-count-" + i));
        }

        long total = eventRepository.count(EventRepository.EventFilter.empty());

        assertThat(total).isGreaterThanOrEqualTo(n);
    }

    @Test
    @DisplayName("count() with eventType filter counts only matching events")
    void count_withEventTypeFilter() {
        eventRepository.save(buildEvent(EventType.HTTP_BLOCK,   "block-1"));
        eventRepository.save(buildEvent(EventType.HTTP_BLOCK,   "block-2"));
        eventRepository.save(buildEvent(EventType.HTTP_REQUEST, "request-1"));

        var filter = new EventRepository.EventFilter(EventType.HTTP_BLOCK, null, null, null, null);
        long blockCount = eventRepository.count(filter);

        assertThat(blockCount).isGreaterThanOrEqualTo(2);
    }

    // ── findAll() ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("findAll() returns events in reverse chronological order")
    void findAll_reverseChronologicalOrder() {
        Instant earlier = Instant.parse("2026-12-28T10:00:00Z");
        Instant later   = Instant.parse("2026-12-28T11:00:00Z");

        eventRepository.save(buildEventAt(EventType.MODSEC_ALERT, "early-event", earlier));
        eventRepository.save(buildEventAt(EventType.MODSEC_ALERT, "late-event", later));

        var filter = new EventRepository.EventFilter(EventType.MODSEC_ALERT, null, null, earlier, later);
        List<CanonicalEvent> events = eventRepository.findAll(filter, 10, 0);

        assertThat(events).hasSizeGreaterThanOrEqualTo(2);
        // First result should have the later timestamp
        assertThat(events.get(0).eventTimestamp())
                .isAfterOrEqualTo(events.get(events.size() - 1).eventTimestamp());
    }

    @Test
    @DisplayName("findAll() with JSONB fields round-trips correctly")
    void findAll_jsonbFieldsRoundTrip() {
        Map<String, Object> fields = Map.of(
                "vhost", "bwapi",
                "status", 200,
                "method", "GET"
        );
        CanonicalEvent event = buildEventWithFields(EventType.HTTP_REQUEST, "jsonb-test", fields);
        eventRepository.save(event);

        var filter = new EventRepository.EventFilter(null, null, "bunkerweb-preprod",
                event.eventTimestamp().minusSeconds(1),
                event.eventTimestamp().plusSeconds(1));
        List<CanonicalEvent> results = eventRepository.findAll(filter, 10, 0);

        assertThat(results).isNotEmpty();
        CanonicalEvent found = results.stream()
                .filter(e -> e.idempotenceKey().equals(event.idempotenceKey()))
                .findFirst()
                .orElseThrow();

        assertThat(found.fields()).containsEntry("vhost", "bwapi");
        assertThat(found.fields()).containsEntry("status", 200);
        assertThat(found.fields()).containsEntry("method", "GET");
    }

    @Test
    @DisplayName("findAll() pagination: page 1 returns different events than page 0")
    void findAll_paginationWorks() {
        for (int i = 0; i < 5; i++) {
            eventRepository.save(buildEvent(EventType.BUNKERWEB_LOG, "paginate-" + i));
        }

        var filter = new EventRepository.EventFilter(EventType.BUNKERWEB_LOG, null, null, null, null);
        List<CanonicalEvent> page0 = eventRepository.findAll(filter, 2, 0);
        List<CanonicalEvent> page1 = eventRepository.findAll(filter, 2, 2);

        assertThat(page0).hasSize(2);
        assertThat(page1).hasSizeGreaterThanOrEqualTo(1);
        // Pages must not overlap
        List<String> page0Keys = page0.stream().map(CanonicalEvent::idempotenceKey).toList();
        List<String> page1Keys = page1.stream().map(CanonicalEvent::idempotenceKey).toList();
        assertThat(page0Keys).doesNotContainAnyElementsOf(page1Keys);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private CanonicalEvent buildEvent(EventType type, String rawLineSuffix) {
        return buildEventAt(type, rawLineSuffix, Instant.now());
    }

    private CanonicalEvent buildEventAt(EventType type, String rawLineSuffix, Instant ts) {
        return buildEventWithFields(type, rawLineSuffix, Map.of("note", rawLineSuffix), ts);
    }

    private CanonicalEvent buildEventWithFields(EventType type, String rawLineSuffix,
                                                 Map<String, Object> fields) {
        return buildEventWithFields(type, rawLineSuffix, fields, Instant.now());
    }

    private CanonicalEvent buildEventWithFields(EventType type, String rawLineSuffix,
                                                 Map<String, Object> fields, Instant ts) {
        String uniqueKey = UUID.randomUUID().toString() + rawLineSuffix;
        long tsNs = ts.getEpochSecond() * 1_000_000_000L + ts.getNano();
        return new CanonicalEvent(
                UUID.randomUUID(),
                hashKey(uniqueKey),
                ts,
                tsNs,
                "bunkerweb-preprod",
                "bw.preprod.access",
                type,
                LogSource.BUNKERWEB_PREPROD,
                "stdout",
                "raw log line: " + rawLineSuffix,
                fields,
                Instant.now()
        );
    }

    private String hashKey(String input) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
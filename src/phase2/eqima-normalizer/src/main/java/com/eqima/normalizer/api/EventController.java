package com.eqima.normalizer.api;

import com.eqima.normalizer.model.CanonicalEvent;
import com.eqima.normalizer.model.EventType;
import com.eqima.normalizer.model.LogSource;
import com.eqima.normalizer.repository.EventRepository;
import com.eqima.normalizer.repository.EventRepository.EventFilter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * REST API for querying normalized events.
 *
 * <p>All query parameters are optional. Timestamps are ISO 8601 (UTC).
 *
 * <h3>Endpoints</h3>
 * <ul>
 *   <li>{@code GET /api/v1/events} — paginated list of events with optional filters</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventRepository eventRepository;

    public EventController(EventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    /**
     * Returns a page of normalized events.
     *
     * @param type           Filter by {@link EventType} name (e.g. HTTP_BLOCK)
     * @param source         Filter by {@link LogSource} name (e.g. BUNKERWEB_PREPROD)
     * @param sourceInstance Filter by source_instance string (e.g. bunkerweb-preprod)
     * @param since          Return events with event_timestamp &ge; this value (ISO 8601)
     * @param until          Return events with event_timestamp &le; this value (ISO 8601)
     * @param page           Zero-based page number (default 0)
     * @param size           Page size, 1–500 (default 50)
     */
    @GetMapping
    public EventPage getEvents(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String sourceInstance,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant until,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {

        // Validate page size
        if (size < 1 || size > 500) {
            size = 50;
        }
        if (page < 0) {
            page = 0;
        }

        EventType eventType = null;
        if (type != null) {
            try { eventType = EventType.valueOf(type.toUpperCase()); }
            catch (IllegalArgumentException ignored) {}
        }

        LogSource logSource = null;
        if (source != null) {
            try { logSource = LogSource.valueOf(source.toUpperCase()); }
            catch (IllegalArgumentException ignored) {}
        }

        EventFilter filter = new EventFilter(eventType, logSource, sourceInstance, since, until);
        long total = eventRepository.count(filter);
        List<CanonicalEvent> events = eventRepository.findAll(filter, size, (long) page * size);

        return new EventPage(events, page, size, total);
    }

    /**
     * Response envelope for a paginated event list.
     */
    public record EventPage(
            List<CanonicalEvent> content,
            int page,
            int size,
            long total,
            int totalPages
    ) {
        public EventPage(List<CanonicalEvent> content, int page, int size, long total) {
            this(content, page, size, total,
                    size > 0 ? (int) Math.ceil((double) total / size) : 0);
        }
    }

    /**
     * Returns the list of valid EventType values (useful for UI/API consumers).
     */
    @GetMapping("/types")
    public Map<String, Object> getEventTypes() {
        return Map.of(
                "eventTypes", EventType.values(),
                "logSources", LogSource.values()
        );
    }
}
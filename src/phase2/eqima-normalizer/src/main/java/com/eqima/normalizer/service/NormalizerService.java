package com.eqima.normalizer.service;

import com.eqima.normalizer.config.NormalizerProperties;
import com.eqima.normalizer.model.CanonicalEvent;
import com.eqima.normalizer.model.EventType;
import com.eqima.normalizer.model.LogSource;
import com.eqima.normalizer.parser.*;
import com.eqima.normalizer.repository.EventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orchestrates the full normalization pipeline for a single Fluent Bit output line:
 *
 * <ol>
 *   <li>Parse outer envelope → {@link FluentBitLine}</li>
 *   <li>Route to the appropriate inner parser based on the Fluent Bit tag</li>
 *   <li>Compute SHA-256 idempotence key</li>
 *   <li>Build {@link CanonicalEvent}</li>
 *   <li>Persist (ON CONFLICT DO NOTHING)</li>
 *   <li>Update Micrometer metrics and daily DB metrics</li>
 * </ol>
 */
@Service
public class NormalizerService {

    private static final Logger log = LoggerFactory.getLogger(NormalizerService.class);

    private final FluentBitLineParser fluentBitLineParser;
    private final AccessLogParser accessLogParser;
    private final NginxErrorParser nginxErrorParser;
    private final ModSecParser modSecParser;
    private final OtherLogParser otherLogParser;
    private final EventRepository eventRepository;
    private final NormalizerProperties props;

    // Micrometer counters — created lazily per event_type tag value
    private final MeterRegistry meterRegistry;
    private final Counter parseErrorCounter;
    private final Map<String, Counter> eventTypeCounters = new ConcurrentHashMap<>();

    // filePath → LogSource (resolved from config at construction time)
    private final Map<String, LogSource> fileSourceMap = new ConcurrentHashMap<>();

    public NormalizerService(FluentBitLineParser fluentBitLineParser,
                             AccessLogParser accessLogParser,
                             NginxErrorParser nginxErrorParser,
                             ModSecParser modSecParser,
                             OtherLogParser otherLogParser,
                             EventRepository eventRepository,
                             NormalizerProperties props,
                             MeterRegistry meterRegistry) {
        this.fluentBitLineParser = fluentBitLineParser;
        this.accessLogParser = accessLogParser;
        this.nginxErrorParser = nginxErrorParser;
        this.modSecParser = modSecParser;
        this.otherLogParser = otherLogParser;
        this.eventRepository = eventRepository;
        this.props = props;
        this.meterRegistry = meterRegistry;

        this.parseErrorCounter = Counter.builder("eqima.normalizer.parse_errors_total")
                .description("Total lines that could not be parsed")
                .register(meterRegistry);

        // Pre-populate fileSourceMap from config
        props.files().forEach(wf -> fileSourceMap.put(wf.path(), wf.source()));
    }

    /**
     * Processes one raw Fluent Bit output line from the given file.
     * Any exception is caught and logged — the watcher must not stop on a bad line.
     */
    public void processLine(String filePath, String rawLine) {
        try {
            processLineInternal(filePath, rawLine);
        } catch (Exception e) {
            log.error("Unexpected error processing line from {}: {}", filePath, e.getMessage(), e);
            parseErrorCounter.increment();
        }
    }

    private void processLineInternal(String filePath, String rawLine) {
        // 1. Parse outer envelope
        Optional<FluentBitLine> maybeEnvelope = fluentBitLineParser.parse(rawLine);
        if (maybeEnvelope.isEmpty()) {
            if (!rawLine.isBlank()) {
                log.debug("Unparseable line in {}: {}", filePath, truncate(rawLine, 120));
                parseErrorCounter.increment();
                eventRepository.saveParseError(filePath, rawLine, "Could not parse Fluent Bit envelope");
            }
            return;
        }

        FluentBitLine envelope = maybeEnvelope.get();

        // 2. Route to inner parser based on tag
        EventType eventType;
        Map<String, Object> fields;

        switch (envelope.tag()) {
            case "bw.preprod.access" -> {
                Optional<AccessLogParser.ParseResult> parsed = accessLogParser.parse(envelope.logLine());
                if (parsed.isPresent()) {
                    eventType = parsed.get().eventType();
                    fields = parsed.get().fields();
                } else {
                    // Fallback: access tag but log line doesn't match — store as OTHER
                    eventType = EventType.UNKNOWN;
                    fields = Map.of("message", envelope.logLine(), "parse_note", "access tag, unmatched format");
                }
            }
            case "bw.preprod.error" -> {
                Optional<NginxErrorParser.ParseResult> parsed = nginxErrorParser.parse(envelope.logLine());
                if (parsed.isPresent()) {
                    eventType = parsed.get().eventType();
                    fields = parsed.get().fields();
                } else {
                    eventType = EventType.NGINX_ERROR;
                    fields = Map.of("message", envelope.logLine());
                }
            }
            case "bw.preprod.modsec" -> {
                Optional<ModSecParser.ParseResult> parsed = modSecParser.parse(envelope.logLine());
                if (parsed.isPresent()) {
                    eventType = parsed.get().eventType();
                    fields = parsed.get().fields();
                } else {
                    eventType = EventType.UNKNOWN;
                    fields = Map.of("message", envelope.logLine(), "parse_note", "modsec tag, unmatched format");
                }
            }
            case "bw.preprod.other" -> {
                OtherLogParser.ParseResult parsed = otherLogParser.parse(envelope.logLine());
                eventType = parsed.eventType();
                fields = parsed.fields();
            }
            default -> {
                log.warn("Unknown tag '{}' — storing as UNKNOWN", envelope.tag());
                eventType = EventType.UNKNOWN;
                fields = Map.of("message", envelope.logLine());
            }
        }

        // 3. Determine LogSource from file path
        LogSource logSource = fileSourceMap.getOrDefault(filePath, LogSource.BUNKERWEB_PREPROD);

        // 4. Compute idempotence key
        String idempotenceKey = computeIdempotenceKey(
                props.sourceInstance(), envelope.eventTimestampNs(), envelope.rawLine());

        // 5. Build CanonicalEvent
        CanonicalEvent event = new CanonicalEvent(
                UUID.randomUUID(),
                idempotenceKey,
                envelope.eventTimestamp(),
                envelope.eventTimestampNs(),
                props.sourceInstance(),
                envelope.tag(),
                eventType,
                logSource,
                envelope.stream(),
                envelope.logLine(),
                fields,
                Instant.now()
        );

        // 6. Persist (idempotent)
        boolean inserted = eventRepository.save(event);
        if (!inserted) {
            log.debug("Duplicate event skipped: {}", idempotenceKey.substring(0, 12));
            return;
        }

        // 7. Update metrics
        eventRepository.incrementMetric(props.sourceInstance(), eventType);
        eventTypeCounters
                .computeIfAbsent(eventType.name(), type ->
                        Counter.builder("eqima.normalizer.events_processed_total")
                                .description("Total events processed by type")
                                .tag("event_type", type)
                                .tag("source", props.sourceInstance())
                                .register(meterRegistry))
                .increment();
    }

    /**
     * SHA-256 of {@code sourceInstance|eventTimestampNs|rawLine}.
     */
    private String computeIdempotenceKey(String sourceInstance, long timestampNs, String rawLine) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String input = sourceInstance + "|" + timestampNs + "|" + rawLine;
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is guaranteed by the JVM spec — cannot happen
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return "null";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "…";
    }
}
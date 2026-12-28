package com.eqima.normalizer.parser;

import com.eqima.normalizer.model.EventType;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Fallback parser for BunkerWeb stdout lines that are not access logs
 * (tag {@code bw.preprod.other}).
 *
 * <p>This covers:
 * <ul>
 *   <li>Python BunkerWeb daemon logs (e.g. {@code [INFO] BunkerWeb loaded})</li>
 *   <li>Nginx ANSI startup banners</li>
 *   <li>Entrypoint messages</li>
 * </ul>
 *
 * <p>No structural parsing is done — the full log line is stored verbatim.
 * EventType is always {@link EventType#BUNKERWEB_LOG}.
 */
@Component
public class OtherLogParser {

    /**
     * Always succeeds — stores the raw line in a {@code message} field.
     */
    public ParseResult parse(String logLine) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("message", logLine);
        return new ParseResult(EventType.BUNKERWEB_LOG, fields);
    }

    public record ParseResult(EventType eventType, Map<String, Object> fields) {}
}
package com.eqima.normalizer.parser;

import com.eqima.normalizer.model.EventType;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses ModSecurity log lines (stderr, tag {@code bw.preprod.modsec}).
 *
 * <p>Two formats are handled:
 *
 * <h3>1. Serial audit boundary lines</h3>
 * <pre>--HEX_ID--SECTION_LETTER--</pre>
 * Example: {@code --abc12345--A--}
 * <p>Sections A through Z delimit parts of a ModSecurity audit log block.
 * Notable sections:
 * <ul>
 *   <li>A — Audit log header (timestamp, unique ID)</li>
 *   <li>B — Request headers</li>
 *   <li>C — Request body</li>
 *   <li>F — Response headers</li>
 *   <li>H — Audit log trailer (matched rules)</li>
 *   <li>Z — Final boundary (end of block)</li>
 * </ul>
 * <p>Note: Phase 1 Fluent Bit config does NOT reconstitute multi-line audit blocks.
 * Each Docker JSON entry is one line. This parser records each boundary individually.
 *
 * <h3>2. Inline alerts (ModSecurity:)</h3>
 * <pre>ModSecurity: Access denied with code 403 (phase 2). ...</pre>
 * <p>These are emitted directly to stderr when a rule triggers in detect/prevent mode.
 * The parser extracts the HTTP status code, phase, and rule ID when present.
 */
@Component
public class ModSecParser {

    // Audit boundary: --hex_id--SECTION_LETTER--
    private static final Pattern AUDIT_BOUNDARY = Pattern.compile(
            "^--([0-9a-f]+)--([A-Z])--\\s*$"
    );

    // Inline alert: ModSecurity: ...
    private static final Pattern INLINE_ALERT = Pattern.compile(
            "^ModSecurity: (.+?)\\s*$"
    );

    // Extract HTTP status code from inline message: "with code NNN"
    private static final Pattern STATUS_CODE = Pattern.compile(
            "with code (\\d{3})"
    );

    // Extract phase from inline message: "(phase N)"
    private static final Pattern PHASE = Pattern.compile(
            "\\(phase (\\d+)\\)"
    );

    // Extract rule id: [id "NNNNN"]
    private static final Pattern RULE_ID = Pattern.compile(
            "\\[id \"(\\d+)\"\\]"
    );

    // Extract unique_id: [unique_id "XXXXX"]
    private static final Pattern UNIQUE_ID = Pattern.compile(
            "\\[unique_id \"([^\"]+)\"\\]"
    );

    // Extract uri: [uri "/path"]
    private static final Pattern URI_FIELD = Pattern.compile(
            "\\[uri \"([^\"]+)\"\\]"
    );

    /**
     * @param logLine The stripped log line (no trailing newline).
     * @return A parse result or empty if the line does not match either ModSec format.
     */
    public Optional<ParseResult> parse(String logLine) {
        // Try audit boundary first
        Matcher auditM = AUDIT_BOUNDARY.matcher(logLine);
        if (auditM.matches()) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("audit_id", auditM.group(1));
            fields.put("section",  auditM.group(2));
            return Optional.of(new ParseResult(EventType.MODSEC_AUDIT_PART, fields));
        }

        // Try inline alert
        Matcher alertM = INLINE_ALERT.matcher(logLine);
        if (alertM.matches()) {
            String message = alertM.group(1);
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("message", message);

            // Extract optional structured fields from the alert message
            extractInt(STATUS_CODE, message, 1).ifPresent(v -> fields.put("status_code", v));
            extractInt(PHASE, message, 1).ifPresent(v -> fields.put("phase", v));
            extractString(RULE_ID, message, 1).ifPresent(v -> fields.put("rule_id", v));
            extractString(UNIQUE_ID, message, 1).ifPresent(v -> fields.put("unique_id", v));
            extractString(URI_FIELD, message, 1).ifPresent(v -> fields.put("uri", v));

            return Optional.of(new ParseResult(EventType.MODSEC_ALERT, fields));
        }

        return Optional.empty();
    }

    private Optional<Integer> extractInt(Pattern p, String input, int group) {
        Matcher m = p.matcher(input);
        if (!m.find()) return Optional.empty();
        try {
            return Optional.of(Integer.parseInt(m.group(group)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private Optional<String> extractString(Pattern p, String input, int group) {
        Matcher m = p.matcher(input);
        return m.find() ? Optional.of(m.group(group)) : Optional.empty();
    }

    public record ParseResult(EventType eventType, Map<String, Object> fields) {}
}
package com.eqima.normalizer.parser;

import java.time.Instant;

/**
 * The parsed outer envelope of a Fluent Bit {@code file} plugin output line.
 *
 * <p>Fluent Bit 5.2.2 default format (one line per flush):
 * <pre>TAG: [FLOAT_TS, {"log":"RAW_LOG\n","stream":"stdout|stderr","time":"ISO8601Z"}]</pre>
 *
 * <p>Example:
 * <pre>
 * bw.preprod.access: [1798465892.858239453, {"log":"bwapi 10.20.31.5 ...\n","stream":"stdout","time":"2026-12-28T13:51:32.858239453Z"}]
 * </pre>
 *
 * @param rawLine          The complete unmodified input line (used in idempotence key).
 * @param tag              Fluent Bit tag, e.g. {@code bw.preprod.access}.
 * @param fluentBitTs      Raw Fluent Bit float timestamp string, e.g. {@code 1798465892.858239453}.
 * @param logLine          The {@code log} field value, stripped of any trailing newline.
 * @param stream           Docker stream: {@code stdout} or {@code stderr}.
 * @param eventTimestamp   Parsed from the Docker {@code time} field (ISO 8601, nanosecond precision).
 * @param eventTimestampNs Nanoseconds since Unix epoch derived from {@code eventTimestamp}.
 */
public record FluentBitLine(
        String rawLine,
        String tag,
        String fluentBitTs,
        String logLine,
        String stream,
        Instant eventTimestamp,
        long eventTimestampNs
) {}
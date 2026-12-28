package com.eqima.normalizer.config;

import com.eqima.normalizer.model.LogSource;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Configuration properties for the EQIMA normalizer.
 * Bound from application.yml under the prefix "eqima.normalizer".
 */
@ConfigurationProperties(prefix = "eqima.normalizer")
public record NormalizerProperties(
        String sourceInstance,
        long pollIntervalMs,
        int batchSize,
        List<WatchedFile> files
) {

    /**
     * A single Fluent Bit output file to watch.
     *
     * @param path   Absolute path, e.g. /var/log/eqima/access.json
     * @param tag    Fluent Bit tag that produced this file, e.g. bw.preprod.access
     * @param source The logical log source (enum)
     */
    public record WatchedFile(
            String path,
            String tag,
            LogSource source
    ) {}
}
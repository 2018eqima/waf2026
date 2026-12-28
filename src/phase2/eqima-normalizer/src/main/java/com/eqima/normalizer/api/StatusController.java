package com.eqima.normalizer.api;

import com.eqima.normalizer.config.NormalizerProperties;
import com.eqima.normalizer.reader.OffsetStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Operational status endpoints.
 *
 * <h3>Endpoints</h3>
 * <ul>
 *   <li>{@code GET /api/v1/status}  — normalizer status and configuration summary</li>
 *   <li>{@code GET /api/v1/offsets} — current byte offsets for all watched files</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1")
public class StatusController {

    private final NormalizerProperties props;
    private final OffsetStore offsetStore;

    public StatusController(NormalizerProperties props, OffsetStore offsetStore) {
        this.props = props;
        this.offsetStore = offsetStore;
    }

    @GetMapping("/status")
    public Map<String, Object> getStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("service",         "eqima-normalizer");
        status.put("phase",           2);
        status.put("sourceInstance",  props.sourceInstance());
        status.put("watchedFiles",    props.files().size());
        status.put("pollIntervalMs",  props.pollIntervalMs());
        status.put("timestamp",       Instant.now());
        return status;
    }

    @GetMapping("/offsets")
    public List<Map<String, Object>> getOffsets() {
        return props.files().stream()
                .map(wf -> {
                    long offset = offsetStore.getOffset(wf.path());
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("path",   wf.path());
                    entry.put("tag",    wf.tag());
                    entry.put("source", wf.source().name());
                    entry.put("byteOffset", offset);
                    return entry;
                })
                .toList();
    }
}
package com.eqima.normalizer.reader;

import com.eqima.normalizer.model.FileOffset;
import com.eqima.normalizer.repository.FileOffsetRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Reads and writes byte offsets for each watched file.
 * Wraps {@link FileOffsetRepository} with convenience methods.
 */
@Component
public class OffsetStore {

    private static final Logger log = LoggerFactory.getLogger(OffsetStore.class);

    private final FileOffsetRepository repository;

    public OffsetStore(FileOffsetRepository repository) {
        this.repository = repository;
    }

    /**
     * Returns the last persisted byte offset for the given file path.
     * Returns 0 if the file has never been tracked.
     */
    @Transactional(readOnly = true)
    public long getOffset(String filePath) {
        return repository.findById(filePath)
                .map(FileOffset::getByteOffset)
                .orElse(0L);
    }

    /**
     * Persists the byte offset for the given file path.
     */
    @Transactional
    public void saveOffset(String filePath, long byteOffset) {
        FileOffset offset = repository.findById(filePath)
                .orElseGet(() -> new FileOffset(filePath, 0L, Instant.now()));
        offset.setByteOffset(byteOffset);
        offset.setLastUpdated(Instant.now());
        repository.save(offset);
        log.debug("Offset saved: {} → {} bytes", filePath, byteOffset);
    }

    /**
     * Resets the offset to 0 (called when file rotation is detected).
     */
    @Transactional
    public void resetOffset(String filePath) {
        log.info("Offset reset to 0 for {} (file rotation detected)", filePath);
        saveOffset(filePath, 0L);
    }
}
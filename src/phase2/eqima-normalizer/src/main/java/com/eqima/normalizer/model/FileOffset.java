package com.eqima.normalizer.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Persistent byte-offset tracking for each Fluent Bit output file.
 * Backed by the {@code eqima_file_offsets} table (created by Flyway V2).
 *
 * <p>When the normalizer restarts, it resumes reading each file from its
 * stored offset, ensuring no line is skipped or double-processed.
 */
@Entity
@Table(name = "eqima_file_offsets")
public class FileOffset {

    @Id
    @Column(name = "file_path", length = 500)
    private String filePath;

    @Column(name = "byte_offset", nullable = false)
    private long byteOffset;

    @Column(name = "last_updated", nullable = false)
    private Instant lastUpdated;

    protected FileOffset() {}

    public FileOffset(String filePath, long byteOffset, Instant lastUpdated) {
        this.filePath = filePath;
        this.byteOffset = byteOffset;
        this.lastUpdated = lastUpdated;
    }

    public String getFilePath() { return filePath; }

    public long getByteOffset() { return byteOffset; }

    public void setByteOffset(long byteOffset) { this.byteOffset = byteOffset; }

    public Instant getLastUpdated() { return lastUpdated; }

    public void setLastUpdated(Instant lastUpdated) { this.lastUpdated = lastUpdated; }
}
package com.eqima.normalizer.repository;

import com.eqima.normalizer.model.FileOffset;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for persistent file offset tracking.
 * Backed by the {@code eqima_file_offsets} table.
 */
public interface FileOffsetRepository extends JpaRepository<FileOffset, String> {
}
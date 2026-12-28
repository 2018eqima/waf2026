package com.eqima.normalizer.reader;

import com.eqima.normalizer.config.NormalizerProperties;
import com.eqima.normalizer.model.LogSource;
import com.eqima.normalizer.service.NormalizerService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link FileWatcherService}.
 *
 * Uses a temporary directory and mocked {@link NormalizerService} and {@link OffsetStore}.
 * Verifies the startup drain, offset tracking, and rotation detection.
 */
@ExtendWith(MockitoExtension.class)
class FileWatcherServiceTest {

    @TempDir
    Path tempDir;

    @Mock
    private NormalizerService normalizerService;

    @Mock
    private OffsetStore offsetStore;

    private Path testFile;
    private NormalizerProperties props;
    private FileWatcherService watcherService;

    @BeforeEach
    void setUp() throws IOException {
        testFile = tempDir.resolve("access.json");
        Files.createFile(testFile);

        props = new NormalizerProperties(
                "bunkerweb-preprod", 1000L, 500,
                List.of(new NormalizerProperties.WatchedFile(
                        testFile.toString(), "bw.preprod.access", LogSource.BUNKERWEB_PREPROD))
        );
        watcherService = new FileWatcherService(props, normalizerService, offsetStore);
    }

    @AfterEach
    void tearDown() {
        watcherService.stop();
    }

    @Test
    @DisplayName("Startup drain processes all complete lines already in the file")
    void start_drainsExistingLines() throws IOException {
        String line1 = "bw.preprod.access: [1234.0, {}]\n";
        String line2 = "bw.preprod.error: [1235.0, {}]\n";
        Files.writeString(testFile, line1 + line2, StandardCharsets.UTF_8);

        when(offsetStore.getOffset(testFile.toString())).thenReturn(0L);

        watcherService.start();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(normalizerService, times(2))
                .processLine(eq(testFile.toString()), captor.capture());

        assertThat(captor.getAllValues()).containsExactly(line1, line2);
    }

    @Test
    @DisplayName("Startup drain resumes from stored offset, skipping already-processed lines")
    void start_resumesFromStoredOffset() throws IOException {
        String line1 = "already-processed\n";
        String line2 = "bw.preprod.access: [1234.0, {}]\n";
        String content = line1 + line2;
        Files.writeString(testFile, content, StandardCharsets.UTF_8);

        long line1Bytes = line1.getBytes(StandardCharsets.UTF_8).length;
        when(offsetStore.getOffset(testFile.toString())).thenReturn(line1Bytes);

        watcherService.start();

        // Only line2 should be processed — line1 was already past the stored offset
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(normalizerService, times(1))
                .processLine(eq(testFile.toString()), captor.capture());
        assertThat(captor.getValue()).isEqualTo(line2);
    }

    @Test
    @DisplayName("Offset is saved after processing lines")
    void start_savesOffsetAfterDrain() throws IOException {
        String line = "bw.preprod.access: [1234.0, {}]\n";
        Files.writeString(testFile, line, StandardCharsets.UTF_8);
        when(offsetStore.getOffset(testFile.toString())).thenReturn(0L);

        watcherService.start();

        long expectedOffset = line.getBytes(StandardCharsets.UTF_8).length;
        verify(offsetStore).saveOffset(testFile.toString(), expectedOffset);
    }

    @Test
    @DisplayName("Partial line at end of file is not processed until newline arrives")
    void partialLine_isNotProcessed() throws IOException {
        // Write a partial line without trailing \n
        Files.writeString(testFile, "incomplete line without newline", StandardCharsets.UTF_8);
        when(offsetStore.getOffset(testFile.toString())).thenReturn(0L);

        watcherService.start();

        verify(normalizerService, never()).processLine(anyString(), anyString());
        // Offset should NOT be advanced (no complete line)
        verify(offsetStore, never()).saveOffset(anyString(), anyLong());
    }

    @Test
    @DisplayName("Empty file produces no processLine calls")
    void emptyFile_producesNoLines() throws IOException {
        when(offsetStore.getOffset(testFile.toString())).thenReturn(0L);

        watcherService.start();

        verify(normalizerService, never()).processLine(anyString(), anyString());
    }

    @Test
    @DisplayName("File rotation detected when file size drops below stored offset")
    void fileRotation_resetsOffset() throws IOException {
        // Simulate: stored offset is 500 bytes but the new file is only 10 bytes
        when(offsetStore.getOffset(testFile.toString())).thenReturn(500L);
        Files.writeString(testFile, "new line\n", StandardCharsets.UTF_8);

        watcherService.start();

        // resetOffset() must be called (rotation detected)
        verify(offsetStore).resetOffset(testFile.toString());
        // Then re-reads from 0
        verify(normalizerService, times(1)).processLine(eq(testFile.toString()), anyString());
    }

    @Test
    @DisplayName("Missing watched file logs a warning but does not throw")
    void missingFile_doesNotThrow() throws IOException {
        Path missing = tempDir.resolve("missing.json");
        props = new NormalizerProperties(
                "bunkerweb-preprod", 1000L, 500,
                List.of(new NormalizerProperties.WatchedFile(
                        missing.toString(), "bw.preprod.access", LogSource.BUNKERWEB_PREPROD))
        );
        watcherService = new FileWatcherService(props, normalizerService, offsetStore);

        // Should not throw
        watcherService.start();

        verify(normalizerService, never()).processLine(anyString(), anyString());
    }

    @Test
    @DisplayName("Multiple lines in one write are all processed")
    void multipleLines_allProcessed() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            sb.append("line").append(i).append("\n");
        }
        Files.writeString(testFile, sb.toString(), StandardCharsets.UTF_8);
        when(offsetStore.getOffset(testFile.toString())).thenReturn(0L);

        watcherService.start();

        verify(normalizerService, times(10)).processLine(anyString(), anyString());
    }
}
package com.eqima.normalizer.reader;

import com.eqima.normalizer.config.NormalizerProperties;
import com.eqima.normalizer.service.NormalizerService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Watches Fluent Bit output files for new content and routes each line to
 * {@link NormalizerService}.
 *
 * <h3>Strategy</h3>
 * <ol>
 *   <li>At startup, each configured file is read from its persisted byte offset.
 *       All complete lines (ending in {@code \n}) are processed immediately.
 *       This drains any lines written while the normalizer was stopped.</li>
 *   <li>A Java NIO {@link WatchService} monitors the parent directory.
 *       On each {@code ENTRY_MODIFY} event for a watched file, the same
 *       "read-from-offset" logic is repeated.</li>
 *   <li>File rotation: if the current file size is smaller than the stored offset,
 *       the file was rotated. The offset is reset to 0 and the file is re-read
 *       from the beginning.</li>
 * </ol>
 *
 * <h3>Partial lines</h3>
 * Only complete lines (terminated by {@code \n}) are processed.
 * Any trailing partial line is left at its current file position for the next read.
 */
@Service
public class FileWatcherService {

    private static final Logger log = LoggerFactory.getLogger(FileWatcherService.class);

    // Read buffer: 128 KB
    private static final int BUFFER_SIZE = 128 * 1024;

    private final NormalizerProperties props;
    private final NormalizerService normalizerService;
    private final OffsetStore offsetStore;

    // filePath → Fluent Bit tag (from config)
    private final Map<String, String> fileTagMap = new HashMap<>();

    private WatchService watchService;
    private ExecutorService executor;
    private volatile boolean running = true;

    public FileWatcherService(NormalizerProperties props,
                              NormalizerService normalizerService,
                              OffsetStore offsetStore) {
        this.props = props;
        this.normalizerService = normalizerService;
        this.offsetStore = offsetStore;
    }

    @PostConstruct
    public void start() throws IOException {
        // Build tag map
        for (NormalizerProperties.WatchedFile wf : props.files()) {
            fileTagMap.put(wf.path(), wf.tag());
        }

        // Drain any lines accumulated while we were stopped
        for (NormalizerProperties.WatchedFile wf : props.files()) {
            Path path = Path.of(wf.path());
            if (Files.exists(path)) {
                drainFile(path);
            } else {
                log.warn("Watched file not yet present, will watch: {}", wf.path());
            }
        }

        // Start WatchService on all parent directories (deduplicated)
        watchService = FileSystems.getDefault().newWatchService();
        props.files().stream()
                .map(wf -> Path.of(wf.path()).getParent())
                .distinct()
                .forEach(dir -> {
                    try {
                        dir.register(watchService, StandardWatchEventKinds.ENTRY_MODIFY,
                                StandardWatchEventKinds.ENTRY_CREATE);
                        log.info("Watching directory: {}", dir);
                    } catch (IOException e) {
                        log.error("Cannot register watch on {}: {}", dir, e.getMessage());
                    }
                });

        executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "eqima-file-watcher");
            t.setDaemon(true);
            return t;
        });
        executor.submit(this::watchLoop);
        log.info("FileWatcherService started — watching {} file(s)", props.files().size());
    }

    @PreDestroy
    public void stop() {
        running = false;
        try {
            if (watchService != null) watchService.close();
        } catch (IOException ignored) {}
        if (executor != null) {
            executor.shutdownNow();
            try { executor.awaitTermination(5, TimeUnit.SECONDS); }
            catch (InterruptedException ignored) {}
        }
        log.info("FileWatcherService stopped");
    }

    private void watchLoop() {
        while (running) {
            WatchKey key;
            try {
                key = watchService.poll(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException | ClosedWatchServiceException e) {
                break;
            }
            if (key == null) continue;

            for (WatchEvent<?> event : key.pollEvents()) {
                WatchEvent.Kind<?> kind = event.kind();
                if (kind == StandardWatchEventKinds.OVERFLOW) continue;

                @SuppressWarnings("unchecked")
                Path relativePath = ((WatchEvent<Path>) event).context();
                Path dir = (Path) key.watchable();
                Path absolutePath = dir.resolve(relativePath);

                if (fileTagMap.containsKey(absolutePath.toString())) {
                    try {
                        drainFile(absolutePath);
                    } catch (IOException e) {
                        log.error("Error reading {}: {}", absolutePath, e.getMessage());
                    }
                }
            }
            key.reset();
        }
    }

    /**
     * Reads all complete lines from the file starting at its stored offset.
     * Handles file rotation (file smaller than stored offset → reset to 0).
     */
    private void drainFile(Path path) throws IOException {
        String filePath = path.toString();
        long offset = offsetStore.getOffset(filePath);

        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            long fileSize = channel.size();

            // Rotation detection
            if (fileSize < offset) {
                log.warn("File {} shrank ({} < offset {}), assuming rotation — resetting offset",
                        filePath, fileSize, offset);
                offsetStore.resetOffset(filePath);
                offset = 0;
            }

            if (fileSize == offset) {
                return; // No new data
            }

            channel.position(offset);

            ByteBuffer buffer = ByteBuffer.allocate(BUFFER_SIZE);
            StringBuilder lineBuffer = new StringBuilder();
            long newOffset = offset;
            int linesProcessed = 0;

            while (channel.read(buffer) > 0) {
                buffer.flip();
                byte[] bytes = new byte[buffer.limit()];
                buffer.get(bytes);
                buffer.clear();

                String chunk = new String(bytes, StandardCharsets.UTF_8);
                lineBuffer.append(chunk);

                // Process complete lines
                int idx;
                while ((idx = lineBuffer.indexOf("\n")) >= 0) {
                    String line = lineBuffer.substring(0, idx + 1); // include \n
                    lineBuffer.delete(0, idx + 1);

                    normalizerService.processLine(filePath, line);
                    newOffset += line.getBytes(StandardCharsets.UTF_8).length;
                    linesProcessed++;
                }
            }

            // Persist offset only after all complete lines have been processed
            if (newOffset > offset) {
                offsetStore.saveOffset(filePath, newOffset);
                log.debug("Drained {} line(s) from {} (offset {} → {})",
                        linesProcessed, filePath, offset, newOffset);
            }
        }
    }
}
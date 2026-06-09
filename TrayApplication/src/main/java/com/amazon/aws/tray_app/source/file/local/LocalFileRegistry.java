package com.amazon.aws.tray_app.source.file.local;

import com.amazon.aws.tray_app.source.chunking.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.file.CsvSchemaService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks CSV files selected on this machine and keeps their backend-only path
 * metadata available for job creation.
 */
@Component
public class LocalFileRegistry {

    // Keyed by UUID so the browser can refer to a selected file without
    // ever learning or resubmitting its local filesystem path.
    private final Map<UUID, RegisteredLocalFile> files = new ConcurrentHashMap<>();
    private final CsvSchemaService csvSchemaService;
    private final PreparedCsvChunkService preparedCsvChunkService;

    public LocalFileRegistry(CsvSchemaService csvSchemaService,
                             PreparedCsvChunkService preparedCsvChunkService) {
        this.csvSchemaService = csvSchemaService;
        this.preparedCsvChunkService = preparedCsvChunkService;
    }

    public RegisteredLocalFile register(Path selectedPath,
                                        long chunkSizeBytes) throws IOException {
        Path path = selectedPath.toAbsolutePath().normalize();

        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("Selected path is not a regular file");
        }
        if (!Files.isReadable(path)) {
            throw new IllegalArgumentException("Selected file is not readable");
        }

        UUID fileId = UUID.randomUUID();
        RegisteredLocalFile file = new RegisteredLocalFile(
                fileId,
                path,
                path.getFileName().toString(),
                Files.size(path),
                csvSchemaService.deriveSchema(path)
        );
        files.put(fileId, file);
        preparedCsvChunkService.prepareAsync(file, chunkSizeBytes);
        return file;
    }

    public RegisteredLocalFile require(UUID fileId) {
        RegisteredLocalFile file = files.get(fileId);
        if (file == null) {
            throw new IllegalArgumentException("Unknown file id");
        }
        return file;
    }

    public void remove(UUID fileId) {
        files.remove(fileId);
        preparedCsvChunkService.discard(fileId);
    }

    public int size() {
        return files.size();
    }
}

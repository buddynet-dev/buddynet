package com.amazon.aws.tray_app.source.file.local;

import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingAssignmentService;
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
    private final StagingAssignmentService stagingAssignmentService;

    public LocalFileRegistry(CsvSchemaService csvSchemaService,
                             PreparedCsvChunkService preparedCsvChunkService,
                             StagingAssignmentService stagingAssignmentService) {
        this.csvSchemaService = csvSchemaService;
        this.preparedCsvChunkService = preparedCsvChunkService;
        this.stagingAssignmentService = stagingAssignmentService;
    }

    public RegisteredLocalFile register(Path selectedPath) throws IOException {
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
                Files.getLastModifiedTime(path).toMillis(),
                csvSchemaService.deriveSchema(path)
        );
        files.put(fileId, file);
        preparedCsvChunkService.prepareAsync(file);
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
        stagingAssignmentService.invalidateFile(fileId);
        preparedCsvChunkService.discard(fileId);
    }

    public int size() {
        return files.size();
    }
}

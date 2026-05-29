package com.amazon.aws.tray_app.source.file.local;

import com.amazon.aws.tray_app.source.file.CsvFilePreparerService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class LocalFileRegistry {

    private final Map<UUID, RegisteredLocalFile> files = new ConcurrentHashMap<>();
    private final CsvFilePreparerService csvFilePreparerService;

    public LocalFileRegistry(CsvFilePreparerService csvFilePreparerService) {
        this.csvFilePreparerService = csvFilePreparerService;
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
                csvFilePreparerService.deriveSchema(path)
        );
        files.put(fileId, file);
        return file;
    }

    public RegisteredLocalFile require(UUID fileId) {
        RegisteredLocalFile file = files.get(fileId);
        if (file == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown file id");
        }
        return file;
    }

    public void remove(UUID fileId) {
        files.remove(fileId);
    }

    public int size() {
        return files.size();
    }
}

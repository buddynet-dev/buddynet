package com.amazon.aws.tray_app.source.file.local.web;

import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.file.local.dto.LocalFileSelectionResponse;
import com.amazon.aws.tray_app.source.file.local.picker.LocalFilePicker;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.unit.DataSize;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Exposes local CSV file selection and lookup endpoints for the frontend.
 */
@RestController
@RequestMapping("/local-files")
public class LocalFileController {

    private final LocalFilePicker localFilePicker;
    private final LocalFileRegistry localFileRegistry;
    private final long defaultChunkSizeBytes;

    public LocalFileController(LocalFilePicker localFilePicker,
                               LocalFileRegistry localFileRegistry,
                               @Value("${source.chunk-size:256MB}") DataSize defaultChunkSize) {
        this.localFilePicker = localFilePicker;
        this.localFileRegistry = localFileRegistry;
        this.defaultChunkSizeBytes = defaultChunkSize.toBytes();
    }

    @PostMapping("/select")
    public LocalFileSelectionResponse selectLocalFile(
            @RequestBody(required = false) LocalFileSelectionRequest request) throws IOException {
        Path selectedPath = localFilePicker.pickCsvFile()
                .orElseThrow(() -> new IllegalArgumentException("No file selected"));
        long chunkSizeBytes = request == null || request.chunkSizeBytes() == null
                ? defaultChunkSizeBytes
                : request.chunkSizeBytes();
        if (chunkSizeBytes <= 0) {
            throw new IllegalArgumentException("Chunk size must be positive");
        }
        RegisteredLocalFile file = localFileRegistry.register(selectedPath, chunkSizeBytes);
        return LocalFileSelectionResponse.from(file);
    }

    @GetMapping("/{fileId}")
    public LocalFileSelectionResponse getLocalFile(@PathVariable UUID fileId) {
        return LocalFileSelectionResponse.from(localFileRegistry.require(fileId));
    }

    @DeleteMapping("/{fileId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteLocalFile(@PathVariable UUID fileId) {
        localFileRegistry.remove(fileId);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleInvalidLocalFile(IllegalArgumentException exception) {
        return ResponseEntity.badRequest()
                .body(new ErrorResponse(exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponse> handleLocalFileSelectionFailure(IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorResponse(exception.getMessage()));
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<ErrorResponse> handleLocalFileReadFailure(IOException exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorResponse("Failed to read selected file: " + exception.getMessage()));
    }

    private record ErrorResponse(String message) {
    }

    record LocalFileSelectionRequest(Long chunkSizeBytes) {
    }
}

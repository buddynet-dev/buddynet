package com.amazon.aws.tray_app.source.model;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Handles file I/O for an uploaded CSV. Saves to a temp file and reads the
 * CSV header to build a {@link CsvSchema}.
 */
public class FileWrapper {

    private final Path filePath;
    private final CsvSchema schema;

    private FileWrapper(Path filePath, CsvSchema schema) {
        this.filePath = filePath;
        this.schema = schema;
    }

    /**
     * Saves the uploaded CSV to a temp file, reads its header row, and returns
     * a {@code FileWrapper} containing the temp path and the derived schema.
     *
     * @param csvFile the uploaded CSV file
     * @return a {@code FileWrapper} ready for use by the job pipeline
     * @throws IOException              if the file cannot be written or read
     * @throws IllegalArgumentException if the CSV file has no header line
     */
    public static FileWrapper prepare(MultipartFile csvFile) throws IOException {
        Path filePath = Files.createTempFile("job-", "-" + csvFile.getOriginalFilename());
        csvFile.transferTo(filePath);

        String headerLine = Files.lines(filePath).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("CSV file has no header"));

        List<ColumnDefinition> columns = Arrays.stream(headerLine.split(","))
                .map(String::trim)
                .map(name -> new ColumnDefinition(name, "VARCHAR"))
                .toList();

        return new FileWrapper(filePath, new CsvSchema(columns));
    }

    /** Returns the path to the saved temp file. */
    public Path filePath() {
        return filePath;
    }

    /** Returns the {@link CsvSchema} derived from the CSV header row. */
    public CsvSchema schema() {
        return schema;
    }
}

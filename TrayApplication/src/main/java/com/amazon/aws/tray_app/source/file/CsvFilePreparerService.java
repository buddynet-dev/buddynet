package com.amazon.aws.tray_app.source.file;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Saves uploaded CSV files and derives a schema from the header row.
 */
@Service
public class CsvFilePreparerService {

    public UploadedCsvFile prepare(MultipartFile csvFile) throws IOException {
        Path filePath = Files.createTempFile("job-", "-" + csvFile.getOriginalFilename());
        csvFile.transferTo(filePath);

        return new UploadedCsvFile(filePath, deriveSchema(filePath));
    }

    public CsvSchema deriveSchema(Path filePath) throws IOException {
        String headerLine = Files.lines(filePath).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("CSV file has no header"));

        List<ColumnDefinition> columns = Arrays.stream(headerLine.split(","))
                .map(String::trim)
                .map(name -> new ColumnDefinition(name, "VARCHAR"))
                .toList();

        return new CsvSchema(columns);
    }
}

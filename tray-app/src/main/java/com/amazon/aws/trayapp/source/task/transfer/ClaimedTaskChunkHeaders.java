package com.amazon.aws.trayapp.source.task.transfer;

import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvDialect;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkHeaders;
import com.amazon.aws.trayapp.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.trayapp.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import org.springframework.http.HttpHeaders;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class ClaimedTaskChunkHeaders {

    public static final String TASK_ID = "X-Tray-Task-Id";
    public static final String JOB_ID = "X-Tray-Job-Id";
    public static final String PER_CHUNK_SQL = "X-Tray-Per-Chunk-Sql";
    public static final String SCHEMA = "X-Tray-Schema";
    public static final String CSV_DIALECT = "X-Tray-Csv-Dialect";
    public static final String RESULT_FORMAT = "X-Tray-Result-Format";

    private ClaimedTaskChunkHeaders() {
    }

    public static HttpHeaders from(TaskAssignmentResponse task) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(TASK_ID, task.taskId().toString());
        headers.add(JOB_ID, task.jobId().toString());
        headers.add(PER_CHUNK_SQL, encoded(task.executionPlan().perChunkSql()));
        headers.add(SCHEMA, encodedSchema(task.executionPlan().schema()));
        headers.add(CSV_DIALECT, encodedDialect(task.executionPlan().schema().dialect()));
        headers.add(RESULT_FORMAT, task.executionPlan().resultTransportFormat().name());
        if (task.stagingChunkId() != null) {
            StagingChunkHeaders.addIdentity(headers, task.stagingChunkId());
        }
        return headers;
    }

    public static TaskAssignmentResponse toTaskAssignment(HttpHeaders headers) {
        return new TaskAssignmentResponse(
                UUID.fromString(required(headers, TASK_ID)),
                UUID.fromString(required(headers, JOB_ID)),
                new TaskExecutionPlan(
                        decoded(required(headers, PER_CHUNK_SQL)),
                        new CsvSchema(
                                decodedColumns(required(headers, SCHEMA)),
                                decodedDialect(headers.getFirst(CSV_DIALECT))),
                        ResultTransportFormat.valueOf(required(headers, RESULT_FORMAT))),
                StagingChunkHeaders.optionalChunkId(headers).orElse(null));
    }

    private static String required(HttpHeaders headers, String headerName) {
        String value = headers.getFirst(headerName);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing claimed task header: " + headerName);
        }
        return value;
    }

    private static String encodedSchema(CsvSchema schema) {
        StringBuilder value = new StringBuilder();
        for (ColumnDefinition column : schema.columns()) {
            if (!value.isEmpty()) {
                value.append(",");
            }
            value.append(encoded(column.name())).append(":").append(encoded(column.type()));
        }
        return encoded(value.toString());
    }

    private static String encodedDialect(CsvDialect dialect) {
        return Stream.of(dialect.delimiter(), dialect.quote(), dialect.escape(),
                        dialect.dateFormat(), dialect.timestampFormat())
                .map(value -> value == null ? "" : encoded(value))
                .collect(Collectors.joining("."));
    }

    private static CsvDialect decodedDialect(String encodedDialect) {
        if (encodedDialect == null || encodedDialect.isBlank()) {
            return CsvDialect.DEFAULT;
        }
        String[] parts = encodedDialect.split("\\.", -1);
        if (parts.length != 5) {
            throw new IllegalArgumentException("Invalid encoded CSV dialect");
        }
        return new CsvDialect(
                decoded(parts[0]),
                decoded(parts[1]),
                decoded(parts[2]),
                parts[3].isEmpty() ? null : decoded(parts[3]),
                parts[4].isEmpty() ? null : decoded(parts[4]));
    }

    private static List<ColumnDefinition> decodedColumns(String encodedSchema) {
        String schemaText = decoded(encodedSchema);
        if (schemaText.isBlank()) {
            return List.of();
        }

        List<ColumnDefinition> columns = new ArrayList<>();
        for (String encodedColumn : schemaText.split(",")) {
            String[] parts = encodedColumn.split(":", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid encoded schema column");
            }
            columns.add(new ColumnDefinition(decoded(parts[0]), decoded(parts[1])));
        }
        return columns;
    }

    private static String encoded(String value) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decoded(String encoded) {
        return new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
    }
}

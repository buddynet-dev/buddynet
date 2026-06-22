package com.amazon.aws.tray_app.source.task.transfer;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkHeaders;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import org.springframework.http.HttpHeaders;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

public final class ClaimedTaskChunkHeaders {

    public static final String TASK_ID = "X-Tray-Task-Id";
    public static final String JOB_ID = "X-Tray-Job-Id";
    public static final String PER_CHUNK_SQL = "X-Tray-Per-Chunk-Sql";
    public static final String SCHEMA = "X-Tray-Schema";
    public static final String RESULT_FORMAT = "X-Tray-Result-Format";

    private ClaimedTaskChunkHeaders() {
    }

    public static HttpHeaders from(TaskAssignmentResponse task) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(TASK_ID, task.taskId().toString());
        headers.add(JOB_ID, task.jobId().toString());
        headers.add(PER_CHUNK_SQL, encoded(task.executionPlan().perChunkSql()));
        headers.add(SCHEMA, encodedSchema(task.executionPlan().schema()));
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
                        decodedSchema(required(headers, SCHEMA)),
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

    private static CsvSchema decodedSchema(String encodedSchema) {
        String schemaText = decoded(encodedSchema);
        if (schemaText.isBlank()) {
            return new CsvSchema(List.of());
        }

        List<ColumnDefinition> columns = new ArrayList<>();
        for (String encodedColumn : schemaText.split(",")) {
            String[] parts = encodedColumn.split(":", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid encoded schema column");
            }
            columns.add(new ColumnDefinition(decoded(parts[0]), decoded(parts[1])));
        }
        return new CsvSchema(columns);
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

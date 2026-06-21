package com.amazon.aws.tray_app.source.task.dto;

import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.CsvSchema;

/**
 * Execution metadata every worker needs for a claimed task.
 */
public record TaskExecutionPlan(
        String perChunkSql,
        CsvSchema schema,
        ResultTransportFormat resultTransportFormat
) {
}

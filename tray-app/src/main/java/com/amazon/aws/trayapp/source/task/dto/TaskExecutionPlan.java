package com.amazon.aws.trayapp.source.task.dto;

import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.CsvSchema;

/**
 * Execution metadata every worker needs for a claimed task.
 */
public record TaskExecutionPlan(
        String perChunkSql,
        CsvSchema schema,
        ResultTransportFormat resultTransportFormat
) {
}

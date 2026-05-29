package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.CsvSchema;

/**
 * Input DTO for query planning containing the SQL query and CSV schema.
 */
public record PlanningRequest(String sql, CsvSchema schema) {
}

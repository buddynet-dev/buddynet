package com.amazon.aws.tray_app.source.query.dto;

/**
 * Input DTO for query planning containing the SQL query and CSV schema.
 */
public record PlanningRequest(String sql, CsvSchema schema) {
}

package com.amazon.aws.trayapp.source.query.dto;

import com.amazon.aws.trayapp.source.schema.CsvSchema;

/**
 * Input data for query planning: the SQL query and the schema of the CSV it
 * will run against.
 */
public record PlanningRequest(String sql, CsvSchema schema) {
}

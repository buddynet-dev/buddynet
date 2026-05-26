package com.amazon.aws.tray_app.source.query.dto;

/**
 * Output DTO containing the two generated SQL queries for distributed execution.
 */
public record PlanningResult(String perChunkSql, String combineSql) {
}

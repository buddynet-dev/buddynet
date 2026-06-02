package com.amazon.aws.tray_app.source.query.dto;

/**
 * SQL generated for distributed execution: one query runs per CSV chunk, and
 * the other combines the partial worker results.
 */
public record PlanningResult(String perChunkSql, String combineSql) {
}

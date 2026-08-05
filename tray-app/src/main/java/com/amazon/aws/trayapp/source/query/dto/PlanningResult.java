package com.amazon.aws.trayapp.source.query.dto;

/**
 * SQL generated for distributed execution: one query runs per CSV chunk, and
 * the other combines the partial worker results.
 */
public record PlanningResult(String perChunkSql, String combineSql) {
}

package com.amazon.aws.tray_app.source.query.dto;

/**
 * Output DTO containing the two generated SQL queries for distributed execution.
 */
public class PlanningResult {
    private String perChunkSql;
    private String combineSql;

    public PlanningResult() {
    }

    public PlanningResult(String perChunkSql, String combineSql) {
        this.perChunkSql = perChunkSql;
        this.combineSql = combineSql;
    }

    public String getPerChunkSql() {
        return perChunkSql;
    }

    public void setPerChunkSql(String perChunkSql) {
        this.perChunkSql = perChunkSql;
    }

    public String getCombineSql() {
        return combineSql;
    }

    public void setCombineSql(String combineSql) {
        this.combineSql = combineSql;
    }
}

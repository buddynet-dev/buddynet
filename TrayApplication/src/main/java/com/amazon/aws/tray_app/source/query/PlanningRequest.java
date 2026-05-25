package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.schema.CsvSchema;

/**
 * Input DTO for query planning containing the SQL query and CSV schema.
 */
public class PlanningRequest {
    private String sql;
    private CsvSchema schema;

    public PlanningRequest() {
    }

    public PlanningRequest(String sql, CsvSchema schema) {
        this.sql = sql;
        this.schema = schema;
    }

    public String getSql() {
        return sql;
    }

    public void setSql(String sql) {
        this.sql = sql;
    }

    public CsvSchema getSchema() {
        return schema;
    }

    public void setSchema(CsvSchema schema) {
        this.schema = schema;
    }
}

package com.amazon.aws.tray_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "query.result")
public class QueryResultProperties {

    private String transport = "auto";
    private int groupCardinalitySampleRows = 10_000;
    private double groupCardinalityUniqueRatioThreshold = 0.25;
    private int groupCardinalityMinSampleRows = 1_000;
    private String groupCardinalityUncertainFormat = "ARROW_IPC_STREAM";

    public String getTransport() { return transport; }
    public void setTransport(String transport) { this.transport = transport; }

    public int getGroupCardinalitySampleRows() { return groupCardinalitySampleRows; }
    public void setGroupCardinalitySampleRows(int rows) {
        if (rows <= 0) throw new IllegalArgumentException("query.result.group-cardinality-sample-rows must be positive");
        this.groupCardinalitySampleRows = rows;
    }

    public double getGroupCardinalityUniqueRatioThreshold() { return groupCardinalityUniqueRatioThreshold; }
    public void setGroupCardinalityUniqueRatioThreshold(double threshold) {
        if (threshold < 0 || threshold > 1) throw new IllegalArgumentException("query.result.group-cardinality-unique-ratio-threshold must be between 0 and 1");
        this.groupCardinalityUniqueRatioThreshold = threshold;
    }

    public int getGroupCardinalityMinSampleRows() { return groupCardinalityMinSampleRows; }
    public void setGroupCardinalityMinSampleRows(int rows) {
        if (rows < 0) throw new IllegalArgumentException("query.result.group-cardinality-min-sample-rows must not be negative");
        this.groupCardinalityMinSampleRows = rows;
    }

    public String getGroupCardinalityUncertainFormat() { return groupCardinalityUncertainFormat; }
    public void setGroupCardinalityUncertainFormat(String format) { this.groupCardinalityUncertainFormat = format; }
}

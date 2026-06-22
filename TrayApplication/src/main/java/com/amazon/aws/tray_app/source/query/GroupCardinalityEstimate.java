package com.amazon.aws.tray_app.source.query;

/**
 * Sampled estimate of how many rows a grouped partial result may produce.
 */
public record GroupCardinalityEstimate(
        long sampleRows,
        long sampleGroups,
        double uniqueRatio,
        boolean uncertain
) {

    public static GroupCardinalityEstimate certain(long sampleRows,
                                                   long sampleGroups) {
        double uniqueRatio = sampleRows == 0
                ? 0
                : (double) sampleGroups / sampleRows;
        return new GroupCardinalityEstimate(
                sampleRows,
                sampleGroups,
                uniqueRatio,
                false);
    }

    public static GroupCardinalityEstimate unknown() {
        return new GroupCardinalityEstimate(0, 0, 0, true);
    }
}

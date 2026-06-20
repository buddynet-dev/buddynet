package com.amazon.aws.tray_app.source.task.result;

import com.amazon.aws.tray_app.worker.result.QueryResult;

import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

/**
 * Captures the state needed to execute and clean up a single merge attempt.
 * @param jobId the id of the job that owned the partial-result store when the merge began
 * @param connection the DuckDB connection may be null when the merge resolves immediately to an empty result
 * @param statement the JDBC statement to execute the combineSQL
 * @param emptyResult empty merge result returned when no partial results table was created
 */
public record MergeContext(UUID jobId,
                           Connection connection,
                           Statement statement,
                           QueryResult emptyResult) {
}

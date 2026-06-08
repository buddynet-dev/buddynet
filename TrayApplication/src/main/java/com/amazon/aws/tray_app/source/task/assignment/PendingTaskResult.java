package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.worker.result.QueryResult;

import java.util.UUID;

/**
 * Immutable hand-off from assignment handling to the asynchronous result
 * recorder.
 *
 * <p>The job id is captured separately from the mutable {@link Task} so the
 * recorder can reject a delayed result after another job has become active.
 * The worker id is retained for diagnostics, while the task and query result
 * contain the state needed to store the partial result and mark that task
 * completed.</p>
 */
record PendingTaskResult(UUID jobId, Task task, UUID workerId, QueryResult result) {
}

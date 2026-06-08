package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.worker.result.QueryResult;

import java.util.UUID;

record PendingTaskResult(UUID jobId, Task task, UUID workerId, QueryResult result) {
}

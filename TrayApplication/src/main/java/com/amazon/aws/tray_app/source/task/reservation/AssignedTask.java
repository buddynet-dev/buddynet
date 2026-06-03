package com.amazon.aws.tray_app.source.task.reservation;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.task.model.Task;

/**
 * Internal pairing of the active job and a task currently assigned from the
 * in-memory queue.
 */
public record AssignedTask(Job job, Task task) {
}

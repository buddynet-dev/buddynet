package com.amazon.aws.tray_app.source.task.reservation;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.task.model.Task;

/**
 * Internal pairing of the active job and a task reserved from its queue.
 */
public record TaskReservation(Job job, Task task) {
}

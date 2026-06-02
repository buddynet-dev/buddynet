package com.amazon.aws.tray_app.source.task;

import com.amazon.aws.tray_app.source.job.Job;

/**
 * Internal pairing of the active job and a task reserved from its queue.
 */
record TaskReservation(Job job, Task task) {
}

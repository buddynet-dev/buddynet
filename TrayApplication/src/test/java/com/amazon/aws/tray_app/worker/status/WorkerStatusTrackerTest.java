package com.amazon.aws.tray_app.worker.status;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class WorkerStatusTrackerTest {

    @Test
    void snapshot_initiallyReportsEnabledIdleWorker() {
        WorkerStatusTracker tracker = new WorkerStatusTracker();

        WorkerStatus status = tracker.snapshot();

        assertThat(status.enabled()).isTrue();
        assertThat(status.state()).isEqualTo(WorkerState.IDLE);
        assertThat(status.currentTaskId()).isNull();
        assertThat(status.currentSourceNode()).isNull();
        assertThat(status.lastCompletedTaskId()).isNull();
        assertThat(status.lastError()).isNull();
    }

    @Test
    void startAndFinishTask_updatesRunningSnapshot() {
        WorkerStatusTracker tracker = new WorkerStatusTracker();
        UUID taskId = UUID.randomUUID();

        tracker.startTask(taskId, "http://source:8080");

        WorkerStatus runningStatus = tracker.snapshot();
        assertThat(runningStatus.state()).isEqualTo(WorkerState.RUNNING);
        assertThat(runningStatus.currentTaskId()).isEqualTo(taskId);
        assertThat(runningStatus.currentSourceNode()).isEqualTo("http://source:8080");

        tracker.finishTask();

        WorkerStatus idleStatus = tracker.snapshot();
        assertThat(idleStatus.state()).isEqualTo(WorkerState.IDLE);
        assertThat(idleStatus.currentTaskId()).isNull();
        assertThat(idleStatus.currentSourceNode()).isNull();
    }

    @Test
    void markTaskCompleted_updatesLastCompletedTask() {
        WorkerStatusTracker tracker = new WorkerStatusTracker();
        UUID taskId = UUID.randomUUID();

        tracker.markTaskCompleted(taskId);

        assertThat(tracker.snapshot().lastCompletedTaskId()).isEqualTo(taskId);
    }

    @Test
    void setEnabled_whenDisabledWithoutRunningTask_setsIdleDisabledSnapshot() {
        WorkerStatusTracker tracker = new WorkerStatusTracker();

        tracker.setEnabled(false);

        WorkerStatus status = tracker.snapshot();
        assertThat(status.enabled()).isFalse();
        assertThat(status.state()).isEqualTo(WorkerState.IDLE);
    }

    @Test
    void markError_recordsErrorStateAndMessage() {
        WorkerStatusTracker tracker = new WorkerStatusTracker();

        tracker.markError("boom");

        WorkerStatus status = tracker.snapshot();
        assertThat(status.state()).isEqualTo(WorkerState.ERROR);
        assertThat(status.lastError()).isEqualTo("boom");
    }
}

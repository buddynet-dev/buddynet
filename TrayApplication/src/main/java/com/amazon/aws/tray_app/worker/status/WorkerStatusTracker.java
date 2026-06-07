package com.amazon.aws.tray_app.worker.status;

import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tracks the worker loop state exposed through the frontend status endpoint.
 */
@Component
public class WorkerStatusTracker {

    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicReference<WorkerState> state = new AtomicReference<>(WorkerState.IDLE);
    private final AtomicReference<UUID> currentTaskId = new AtomicReference<>();
    private final AtomicReference<String> currentSourceNode = new AtomicReference<>();
    private final AtomicReference<UUID> lastCompletedTaskId = new AtomicReference<>();
    private final AtomicReference<String> lastError = new AtomicReference<>();

    public WorkerStatus snapshot() {
        return new WorkerStatus(
                enabled.get(),
                state.get(),
                currentTaskId.get(),
                currentSourceNode.get(),
                lastCompletedTaskId.get(),
                lastError.get()
        );
    }

    public boolean isEnabled() {
        return enabled.get();
    }

    public void setEnabled(boolean enabled) {
        this.enabled.set(enabled);
        if (!enabled && !isRunningTask()) {
            state.set(WorkerState.IDLE);
        }
    }

    public String currentSourceNode() {
        return currentSourceNode.get();
    }

    public boolean isRunningTask() {
        return currentTaskId.get() != null;
    }

    public void startTask(UUID taskId, String sourceNode) {
        state.set(WorkerState.RUNNING);
        currentTaskId.set(taskId);
        currentSourceNode.set(sourceNode);
        lastError.set(null);
    }

    public void finishTask() {
        currentTaskId.set(null);
        currentSourceNode.set(null);
        state.set(WorkerState.IDLE);
    }

    public void markTaskCompleted(UUID taskId) {
        lastCompletedTaskId.set(taskId);
    }

    public void markError(String error) {
        state.set(WorkerState.ERROR);
        lastError.set(error);
    }
}

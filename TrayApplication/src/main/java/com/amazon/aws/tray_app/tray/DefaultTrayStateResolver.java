package com.amazon.aws.tray_app.tray;

import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.task.model.TaskStatus;
import com.amazon.aws.tray_app.worker.WorkerService;
import org.springframework.stereotype.Component;

@Component
class DefaultTrayStateResolver implements TrayStateResolver {

    private final JobService jobService;
    private final WorkerService workerService;

    DefaultTrayStateResolver(JobService jobService, WorkerService workerService) {
        this.jobService = jobService;
        this.workerService = workerService;
    }

    @Override
    public TrayState state() {
        if (jobService.hasRunningJob()) return TrayState.SOURCE;
        return workerService.status().enabled() ? TrayState.WORKER_ON : TrayState.WORKER_OFF;
    }

    @Override
    public float progress() {
        var job = jobService.activeJob();
        if (job == null || job.tasks().isEmpty()) return 0f;
        long completed = job.tasks().stream()
                .filter(t -> t.status() == TaskStatus.COMPLETED)
                .count();
        return (float) completed / job.tasks().size();
    }

    @Override
    public String statusText() {
        return switch (state()) {
            case WORKER_OFF -> "Idle";
            case WORKER_ON  -> "Active";
            case SOURCE     -> {
                var job = jobService.activeJob();
                if (job != null && !job.tasks().isEmpty()) {
                    long done = job.tasks().stream()
                            .filter(t -> t.status() == TaskStatus.COMPLETED)
                            .count();
                    yield done + " / " + job.tasks().size() + " tasks";
                }
                yield "Running job";
            }
        };
    }
}

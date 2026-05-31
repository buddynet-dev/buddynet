package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.ChunkingResult;
import com.amazon.aws.tray_app.source.chunking.CsvChunkerService;
import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.query.PlanningRequest;
import com.amazon.aws.tray_app.source.query.PlanningResult;
import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import com.amazon.aws.tray_app.source.task.Task;
import com.amazon.aws.tray_app.source.task.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.TaskStatus;
import com.amazon.aws.tray_app.worker.LocalWorkAvailableEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class JobService {

    private volatile Job activeJob;

    private final LocalFileRegistry localFileRegistry;
    private final CsvChunkerService csvChunkerService;
    private final QueryPlannerService queryPlannerService;
    private final TaskAssignmentService taskAssignmentService;
    private final ApplicationEventPublisher eventPublisher;

    public JobService(LocalFileRegistry localFileRegistry,
                      CsvChunkerService csvChunkerService,
                      QueryPlannerService queryPlannerService,
                      TaskAssignmentService taskAssignmentService,
                      ApplicationEventPublisher eventPublisher) {
        this.localFileRegistry = localFileRegistry;
        this.csvChunkerService = csvChunkerService;
        this.queryPlannerService = queryPlannerService;
        this.taskAssignmentService = taskAssignmentService;
        this.eventPublisher = eventPublisher;
    }

    public synchronized Job createJob(UUID fileId, String pipeline, long chunkSizeBytes) {
        if (activeJob != null && activeJob.status() == JobStatus.RUNNING) {
            throw new IllegalStateException("This node already has an active job");
        }

        RegisteredLocalFile localFile = localFileRegistry.require(fileId);

        try {
            PlanningResult plan = queryPlannerService.plan(
                    new PlanningRequest(pipeline, localFile.schema()));

            ChunkingResult chunkingResult = csvChunkerService.computeBoundaries(
                    localFile.path(), chunkSizeBytes);

            if (chunkingResult.chunks().isEmpty()) {
                throw new IllegalArgumentException("CSV file has no data rows");
            }

            List<Task> tasks = chunkingResult.chunks().stream()
                    .map(chunk -> new Task(UUID.randomUUID(), chunk, plan.perChunkSql()))
                    .toList();

            Job job = new Job(UUID.randomUUID(), localFile.path(),
                    plan.combineSql(), JobStatus.RUNNING, tasks);
            taskAssignmentService.start(job);
            activeJob = job;
            eventPublisher.publishEvent(new LocalWorkAvailableEvent());
            return job;
        } catch (InvalidSqlException | NonParallelizableException | SchemaValidationException e) {
            throw new IllegalArgumentException("Invalid job query: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Failed to create job: " + e.getMessage(), e);
        }
    }

    public boolean hasRunningJob() {
        return activeJob != null
                && activeJob.status() == JobStatus.RUNNING;
    }

    public Job activeJob() {
        return activeJob;
    }

    public Optional<JobProgressResponse> progress(UUID jobId) {
        Job job = activeJob;
        if (job == null || !job.jobId().equals(jobId)) {
            return Optional.empty();
        }

        return Optional.of(new JobProgressResponse(
                job.jobId(),
                job.status(),
                job.tasks().size(),
                countTasks(job, TaskStatus.PENDING),
                countTasks(job, TaskStatus.ASSIGNED),
                countTasks(job, TaskStatus.COMPLETED),
                countTasks(job, TaskStatus.FAILED)
        ));
    }

    private long countTasks(Job job, TaskStatus status) {
        return job.tasks().stream()
                .filter(task -> task.status() == status)
                .count();
    }
}

package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.boundary.ChunkingResult;
import com.amazon.aws.tray_app.source.chunking.boundary.CsvChunkerService;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkPlan;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.query.ResultTransportStrategyService;
import com.amazon.aws.tray_app.source.query.dto.PlanningRequest;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;
import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.model.TaskStatus;
import com.amazon.aws.tray_app.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.tray_app.config.SourceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Creates and exposes the single active source job owned by this node.
 */
@Service
public class JobService {

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private volatile Job activeJob;

    private final LocalFileRegistry localFileRegistry;
    private final CsvChunkerService csvChunkerService;
    private final PreparedCsvChunkService preparedCsvChunkService;
    private final QueryPlannerService queryPlannerService;
    private final ResultTransportStrategyService resultTransportStrategyService;
    private final TaskAssignmentService taskAssignmentService;
    private final ApplicationEventPublisher eventPublisher;
    private final long chunkSizeBytes;

    @Autowired
    public JobService(LocalFileRegistry localFileRegistry,
                      CsvChunkerService csvChunkerService,
                      PreparedCsvChunkService preparedCsvChunkService,
                      QueryPlannerService queryPlannerService,
                      ResultTransportStrategyService resultTransportStrategyService,
                      TaskAssignmentService taskAssignmentService,
                      ApplicationEventPublisher eventPublisher,
                      SourceProperties sourceProperties) {
        this(localFileRegistry, csvChunkerService, preparedCsvChunkService, queryPlannerService,
                resultTransportStrategyService, taskAssignmentService, eventPublisher,
                sourceProperties.getChunkSize());
    }

    JobService(LocalFileRegistry localFileRegistry,
               CsvChunkerService csvChunkerService,
               PreparedCsvChunkService preparedCsvChunkService,
               QueryPlannerService queryPlannerService,
               ResultTransportStrategyService resultTransportStrategyService,
               TaskAssignmentService taskAssignmentService,
               ApplicationEventPublisher eventPublisher,
               DataSize chunkSize) {
        this.localFileRegistry = localFileRegistry;
        this.csvChunkerService = csvChunkerService;
        this.preparedCsvChunkService = preparedCsvChunkService;
        this.queryPlannerService = queryPlannerService;
        this.resultTransportStrategyService = resultTransportStrategyService;
        this.taskAssignmentService = taskAssignmentService;
        this.eventPublisher = eventPublisher;
        this.chunkSizeBytes = chunkSize.toBytes();
    }

    public synchronized Job createJob(UUID fileId, String pipeline) {
        if (activeJob != null && activeJob.status() == JobStatus.RUNNING) {
            throw new IllegalStateException("This node already has an active job");
        }

        long createStart = System.nanoTime();
        RegisteredLocalFile localFile = localFileRegistry.require(fileId);

        try {
            long planningStart = System.nanoTime();
            PlanningResult plan = queryPlannerService.plan(
                    new PlanningRequest(pipeline, localFile.schema()));
            long planningNanos = System.nanoTime() - planningStart;

            long transportStart = System.nanoTime();
            var resultTransportFormat = resultTransportStrategyService.choose(
                    pipeline,
                    localFile.path(),
                    localFile.schema());
            long transportNanos = System.nanoTime() - transportStart;

            long preparedPlanStart = System.nanoTime();
            Optional<PreparedCsvChunkPlan> preparedPlan =
                    preparedCsvChunkService.plan(fileId);
            long preparedPlanNanos = System.nanoTime() - preparedPlanStart;
            if (preparedPlan.isEmpty()) {
                preparedCsvChunkService.discard(fileId);
            }

            long chunkingStart = System.nanoTime();
            ChunkingResult chunkingResult = preparedPlan
                    .map(preparation -> new ChunkingResult(
                            preparation.headerBoundary(),
                            preparation.chunkBoundaries()))
                    .orElseGet(() -> csvChunkerService.computeBoundaries(
                            localFile.path(), chunkSizeBytes));
            long chunkingNanos = System.nanoTime() - chunkingStart;

            if (chunkingResult.chunks().isEmpty()) {
                preparedCsvChunkService.discard(fileId);
                throw new IllegalArgumentException("CSV file has no data rows");
            }

            long taskBuildStart = System.nanoTime();
            List<Task> tasks = preparedPlan
                    .map(preparation -> IntStream.range(
                                    0,
                                    preparation.chunkBoundaries().size())
                            .mapToObj(index -> {
                                var stagingId = new StagingChunkId(
                                        fileId,
                                        preparation.generationId(),
                                        index);
                                return new Task(
                                        UUID.randomUUID(),
                                        preparation.chunkBoundaries().get(index),
                                        plan.perChunkSql(),
                                        null,
                                        stagingId,
                                        preparation.isSourceOwned(index));
                            })
                            .toList())
                    .orElseGet(() -> IntStream.range(
                                    0,
                                    chunkingResult.chunks().size())
                            .mapToObj(index -> new Task(
                                    UUID.randomUUID(),
                                    chunkingResult.chunks().get(index),
                                    plan.perChunkSql(),
                                    null,
                                    null,
                                    false))
                            .toList());
            long taskBuildNanos = System.nanoTime() - taskBuildStart;

            Job job = new Job(
                    UUID.randomUUID(),
                    localFile.path(),
                    chunkingResult.headerBoundary(),
                    localFile.schema(),
                    plan.combineSql(),
                    resultTransportFormat,
                    JobStatus.RUNNING,
                    tasks,
                    chunkSizeBytes);
            taskAssignmentService.start(job);
            activeJob = job;
            eventPublisher.publishEvent(new LocalWorkAvailableEvent());
            long sourceOwnedTasks = tasks.stream()
                    .filter(Task::sourceOwned)
                    .count();
            log.info("Created job {} for file {} with {} task(s) resultTransportFormat={} preparationGeneration={} sourceOwnedTasks={} remoteEligibleTasks={} planning={}ms transportDecision={}ms prechunkPlan={}ms chunking={}ms taskBuild={}ms total={}ms",
                    job.jobId(),
                    fileId,
                    job.tasks().size(),
                    resultTransportFormat,
                    preparedPlan.map(PreparedCsvChunkPlan::generationId).orElse(null),
                    sourceOwnedTasks,
                    tasks.size() - sourceOwnedTasks,
                    millis(planningNanos),
                    millis(transportNanos),
                    millis(preparedPlanNanos),
                    millis(chunkingNanos),
                    millis(taskBuildNanos),
                    millis(System.nanoTime() - createStart));
            return job;
        } catch (InvalidSqlException | NonParallelizableException | SchemaValidationException e) {
            log.warn("Job creation rejected by query validation: {}", e.getMessage());
            throw new IllegalArgumentException("Invalid job query: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            log.warn("Job creation failed: {}", e.getMessage());
            throw e;
        } catch (Exception e) {
            log.warn("Job creation failed unexpectedly: {}", e.getMessage());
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

    public synchronized boolean cancelJob(UUID jobId) {
        Job job = activeJob;
        if (job == null || !job.jobId().equals(jobId)) {
            log.info("Cancel requested for job {} but it is not the active job", shortId(jobId));
            return false;
        }

        if (job.status() != JobStatus.RUNNING) {
            log.info("Cancel requested for job {} but current status is {}", shortId(jobId), job.status());
            return false;
        }

        log.info("Cancel requested for active job {}; hasRunningJobBefore={}",
                shortId(jobId), hasRunningJob());
        boolean canceled = taskAssignmentService.cancel(job);
        log.info("Cancel request for job {} completed; canceled={}, status={}, hasRunningJobAfter={}",
                shortId(jobId), canceled, job.status(), hasRunningJob());
        return canceled;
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

    private long millis(long nanos) {
        return nanos / 1_000_000;
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

}

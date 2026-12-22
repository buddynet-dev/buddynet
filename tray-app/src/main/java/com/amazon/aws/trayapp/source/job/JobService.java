package com.amazon.aws.trayapp.source.job;

import com.amazon.aws.trayapp.source.chunking.boundary.ChunkingResult;
import com.amazon.aws.trayapp.source.chunking.boundary.CsvChunkerService;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunkPlan;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;
import com.amazon.aws.trayapp.source.file.local.LocalFileRegistry;
import com.amazon.aws.trayapp.source.file.local.RegisteredLocalFile;
import com.amazon.aws.trayapp.source.query.ResultTransportStrategyService;
import com.amazon.aws.trayapp.source.query.dto.PlanningRequest;
import com.amazon.aws.trayapp.source.query.dto.PlanningResult;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.query.QueryPlannerService;
import com.amazon.aws.trayapp.source.query.exception.InvalidSqlException;
import com.amazon.aws.trayapp.source.query.exception.NonParallelizableException;
import com.amazon.aws.trayapp.source.schema.SchemaValidationException;
import com.amazon.aws.trayapp.source.task.model.Task;
import com.amazon.aws.trayapp.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.trayapp.source.task.model.TaskStatus;
import com.amazon.aws.trayapp.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.trayapp.config.SourceProperties;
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
    private final boolean distribute;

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
                sourceProperties.getChunkSize(), sourceProperties.isDistribute());
    }

    JobService(LocalFileRegistry localFileRegistry,
               CsvChunkerService csvChunkerService,
               PreparedCsvChunkService preparedCsvChunkService,
               QueryPlannerService queryPlannerService,
               ResultTransportStrategyService resultTransportStrategyService,
               TaskAssignmentService taskAssignmentService,
               ApplicationEventPublisher eventPublisher,
               DataSize chunkSize,
               boolean distribute) {
        this.localFileRegistry = localFileRegistry;
        this.csvChunkerService = csvChunkerService;
        this.preparedCsvChunkService = preparedCsvChunkService;
        this.queryPlannerService = queryPlannerService;
        this.resultTransportStrategyService = resultTransportStrategyService;
        this.taskAssignmentService = taskAssignmentService;
        this.eventPublisher = eventPublisher;
        this.chunkSizeBytes = chunkSize.toBytes();
        this.distribute = distribute;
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
            // Choosing a format can scan the file, which only pays off when results
            // have to cross the network.
            var resultTransportFormat = distribute
                    ? resultTransportStrategyService.choose(
                            pipeline,
                            localFile.path(),
                            localFile.schema())
                    : ResultTransportFormat.ARROW_IPC_STREAM;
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
                            localFile.path(), distribute ? chunkSizeBytes : Math.max(1, localFile.sizeBytes())));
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
                                    // A local job reads the original file directly.
                                    distribute ? null : localFile.path(),
                                    null,
                                    !distribute))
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
                    chunkSizeBytes,
                    !distribute);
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

    /** Local-only jobs run here even when this node has stopped helping others. */
    public boolean hasRunningLocalOnlyJob() {
        Job job = activeJob;
        return job != null && job.localOnly() && job.status() == JobStatus.RUNNING;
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
                countTasks(job, TaskStatus.FAILED),
                job.failureReason(),
                job.localOnly()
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

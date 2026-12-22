package com.amazon.aws.trayapp.source.job;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.chunking.boundary.ChunkingResult;
import com.amazon.aws.trayapp.source.chunking.boundary.CsvChunkerService;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunk;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunkPlan;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.trayapp.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;
import com.amazon.aws.trayapp.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.trayapp.source.file.local.LocalFileRegistry;
import com.amazon.aws.trayapp.source.file.local.RegisteredLocalFile;
import com.amazon.aws.trayapp.source.query.ResultTransportStrategyService;
import com.amazon.aws.trayapp.source.query.dto.PlanningResult;
import com.amazon.aws.trayapp.source.query.QueryPlannerService;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.instrumentation.TaskMetricsCollector;
import com.amazon.aws.trayapp.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.trayapp.source.task.result.ResultMergeService;
import com.amazon.aws.trayapp.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.trayapp.source.task.assignment.JobBenchmarkReporter;
import com.amazon.aws.trayapp.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.trayapp.source.task.assignment.TaskResultRecorder;
import com.amazon.aws.trayapp.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.status.WorkerStatusTracker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.util.unit.DataSize;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobServiceTest {

    private UUID fileId;
    private LocalFileRegistry localFileRegistry;
    private CsvChunkerService csvChunkerService;
    private PreparedCsvChunkService preparedCsvChunkService;
    private QueryPlannerService queryPlannerService;
    private ResultTransportStrategyService resultTransportStrategyService;
    private TaskAssignmentService taskAssignmentService;
    private ApplicationEventPublisher eventPublisher;
    private JobService jobService;

    @BeforeEach
    void setUp() throws Exception {
        localFileRegistry = mock(LocalFileRegistry.class);
        csvChunkerService = mock(CsvChunkerService.class);
        preparedCsvChunkService = mock(PreparedCsvChunkService.class);
        queryPlannerService = mock(QueryPlannerService.class);
        resultTransportStrategyService = mock(ResultTransportStrategyService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        TaskResultRecorder taskResultRecorder = new TaskResultRecorder(
                new ResultMergeService(),
                eventPublisher,
                new JobBenchmarkReporter(
                        mock(TaskMetricsCollector.class),
                        mock(BaselineBenchmarkService.class)));
        WorkerStatusTracker workerStatusTracker = new WorkerStatusTracker();
        workerStatusTracker.setEnabled(false);
        taskAssignmentService = new TaskAssignmentService(
                taskResultRecorder,
                eventPublisher,
                mock(StagingAssignmentService.class),
                preparedCsvChunkService,
                workerStatusTracker,
                Duration.ofSeconds(10));
        jobService = newJobService(true);

        fileId = UUID.randomUUID();
        Path filePath = Path.of("data.csv");
        CsvSchema schema = new CsvSchema(List.of());
        when(localFileRegistry.require(fileId))
                .thenReturn(new RegisteredLocalFile(fileId, filePath, "data.csv", 20L, 1L, schema));
        when(queryPlannerService.plan(any()))
                .thenReturn(new PlanningResult("SELECT * FROM data", "SELECT * FROM partial_results"));
        when(resultTransportStrategyService.choose(any(), any(), any()))
                .thenReturn(ResultTransportFormat.ARROW_IPC_STREAM);
        when(csvChunkerService.computeBoundaries(eq(filePath), eq(10L)))
                .thenReturn(new ChunkingResult(new ChunkBoundary(0, 1), List.of(
                        new ChunkBoundary(1, 10),
                        new ChunkBoundary(10, 20)
                )));
        when(preparedCsvChunkService.plan(fileId))
                .thenReturn(java.util.Optional.empty());
    }

    @Test
    void createJob_createsActiveRunningJobAndStartsTaskAssignment() {
        Job job = createJob();

        assertThat(jobService.activeJob()).isSameAs(job);
        assertThat(jobService.hasRunningJob()).isTrue();
        assertThat(job.resultTransportFormat())
                .isEqualTo(ResultTransportFormat.ARROW_IPC_STREAM);
        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isPresent();
        verify(eventPublisher).publishEvent(any(LocalWorkAvailableEvent.class));
    }

    @Test
    void createJob_resolvesReadyPreparedChunkWhenTaskIsAssigned() {
        Path preparedFile = Path.of("prepared.csv");
        ChunkBoundary header = new ChunkBoundary(0, 1);
        ChunkBoundary chunk = new ChunkBoundary(1, 20);
        UUID generationId = UUID.randomUUID();
        StagingChunkId stagingChunkId =
                new StagingChunkId(fileId, generationId, 0);
        when(preparedCsvChunkService.plan(fileId))
                .thenReturn(java.util.Optional.of(new PreparedCsvChunkPlan(
                        fileId,
                        generationId,
                        header,
                        List.of(chunk),
                        0)));
        when(preparedCsvChunkService.readyChunk(stagingChunkId))
                .thenReturn(java.util.Optional.of(new PreparedCsvChunk(
                        stagingChunkId,
                        chunk,
                        preparedFile,
                        20L)));

        Job job = createJob();

        assertThat(job.tasks()).hasSize(1);
        assertThat(job.tasks().getFirst().preparedChunkFile()).isNull();
        assertThat(job.tasks().getFirst().stagingChunkId()).isEqualTo(stagingChunkId);
        assertThat(job.tasks().getFirst().sourceOwned()).isFalse();
        UUID workerId = UUID.randomUUID();
        TaskAssignmentResponse assignment =
                taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();
        assertThat(taskAssignmentService.assignedTaskChunk(
                assignment.taskId(),
                workerId).orElseThrow().preparedChunkFile())
                .isEqualTo(preparedFile);
        verify(csvChunkerService, org.mockito.Mockito.never())
                .computeBoundaries(any(), anyLong());
    }

    @Test
    void createJob_usesPlanWhileRemainingChunksAreStillBeingPrepared() {
        ChunkBoundary header = new ChunkBoundary(0, 1);
        ChunkBoundary firstBoundary = new ChunkBoundary(1, 10);
        ChunkBoundary secondBoundary = new ChunkBoundary(10, 20);
        UUID generationId = UUID.randomUUID();
        StagingChunkId firstId = new StagingChunkId(fileId, generationId, 0);
        StagingChunkId secondId = new StagingChunkId(fileId, generationId, 1);
        Path firstPreparedFile = Path.of("prepared-0.csv");
        when(preparedCsvChunkService.plan(fileId))
                .thenReturn(java.util.Optional.of(new PreparedCsvChunkPlan(
                        fileId,
                        generationId,
                        header,
                        List.of(firstBoundary, secondBoundary),
                        1)));
        when(preparedCsvChunkService.readyChunk(firstId))
                .thenReturn(java.util.Optional.of(new PreparedCsvChunk(
                        firstId,
                        firstBoundary,
                        firstPreparedFile,
                        10L)));

        Job job = createJob();

        assertThat(job.tasks()).hasSize(2);
        assertThat(job.tasks().get(0).preparedChunkFile()).isNull();
        assertThat(job.tasks().get(0).stagingChunkId()).isEqualTo(firstId);
        assertThat(job.tasks().get(0).sourceOwned()).isFalse();
        assertThat(job.tasks().get(1).preparedChunkFile()).isNull();
        assertThat(job.tasks().get(1).stagingChunkId()).isEqualTo(secondId);
        assertThat(job.tasks().get(1).sourceOwned()).isTrue();
        verify(csvChunkerService, org.mockito.Mockito.never())
                .computeBoundaries(any(), anyLong());
    }

    @Test
    void createJob_whenActiveJobExists_rejectsSecondJob() {
        createJob();

        assertThatThrownBy(() -> jobService.createJob(fileId, "SELECT * FROM data"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("active job");
    }

    @Test
    void createJob_whenCsvHasNoDataRows_rejectsJob() {
        Path filePath = Path.of("data.csv");
        when(csvChunkerService.computeBoundaries(eq(filePath), eq(10L)))
                .thenReturn(new ChunkingResult(new ChunkBoundary(0, 1), List.of()));

        assertThatThrownBy(() -> jobService.createJob(fileId, "SELECT * FROM data"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no data rows");
        assertThat(jobService.activeJob()).isNull();
        assertThat(jobService.hasRunningJob()).isFalse();
        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isEmpty();
    }

    @Test
    void hasRunningJob_returnsFalseAfterAllAssignedTasksComplete() {
        createJob();
        UUID firstWorker = UUID.randomUUID();
        UUID secondWorker = UUID.randomUUID();
        TaskAssignmentResponse firstTask = taskAssignmentService.assignNextRemoteTask(firstWorker).orElseThrow();
        TaskAssignmentResponse secondTask = taskAssignmentService.assignNextRemoteTask(secondWorker).orElseThrow();

        assertThat(taskAssignmentService.recordTaskResult(firstTask.taskId(), firstWorker, queryResult(1))).isTrue();
        assertThat(taskAssignmentService.recordTaskResult(secondTask.taskId(), secondWorker, queryResult(2))).isTrue();
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(jobService.activeJob().status()).isEqualTo(JobStatus.COMPLETED));

        assertThat(jobService.activeJob().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(jobService.hasRunningJob()).isFalse();
        assertThat(createJob().status()).isEqualTo(JobStatus.RUNNING);
    }

    @Test
    void cancelJob_marksJobCanceledAndAllowsAnotherJob() {
        Job job = createJob();

        assertThat(jobService.cancelJob(job.jobId())).isTrue();

        assertThat(job.status()).isEqualTo(JobStatus.CANCELED);
        assertThat(jobService.hasRunningJob()).isFalse();
        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isEmpty();
        assertThat(createJob().status()).isEqualTo(JobStatus.RUNNING);
    }

    @Test
    void cancelJob_whenJobDoesNotMatch_returnsFalse() {
        Job job = createJob();

        assertThat(jobService.cancelJob(UUID.randomUUID())).isFalse();

        assertThat(job.status()).isEqualTo(JobStatus.RUNNING);
        assertThat(jobService.hasRunningJob()).isTrue();
    }

    @Test
    void createJob_withoutDistribution_runsOneLocalTaskOverTheOriginalFile() {
        Path filePath = Path.of("data.csv");
        when(csvChunkerService.computeBoundaries(eq(filePath), eq(20L)))
                .thenReturn(new ChunkingResult(
                        new ChunkBoundary(0, 1), List.of(new ChunkBoundary(1, 20))));
        JobService localJobService = newJobService(false);

        Job job = localJobService.createJob(fileId, "SELECT * FROM data");

        assertThat(job.localOnly()).isTrue();
        assertThat(localJobService.hasRunningLocalOnlyJob()).isTrue();
        assertThat(job.tasks()).singleElement().satisfies(task -> {
            assertThat(task.sourceOwned()).isTrue();
            assertThat(task.preparedChunkFile()).isEqualTo(filePath);
        });
        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isEmpty();
        verify(resultTransportStrategyService, org.mockito.Mockito.never())
                .choose(any(), any(), any());
    }

    private JobService newJobService(boolean distribute) {
        return new JobService(localFileRegistry, csvChunkerService, preparedCsvChunkService,
                queryPlannerService, resultTransportStrategyService,
                taskAssignmentService, eventPublisher,
                DataSize.ofBytes(10), distribute);
    }

    private Job createJob() {
        return jobService.createJob(fileId, "SELECT * FROM data");
    }

    private static QueryResult queryResult(int id) {
        return new QueryResult(
                List.of("id"),
                List.of("INTEGER"),
                List.of(List.of(id)));
    }
}


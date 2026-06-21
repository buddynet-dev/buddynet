package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.chunking.boundary.ChunkingResult;
import com.amazon.aws.tray_app.source.chunking.boundary.CsvChunkerService;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkPlan;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;
import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.assignment.JobBenchmarkReporter;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.assignment.TaskResultRecorder;
import com.amazon.aws.tray_app.worker.event.LocalWorkAvailableEvent;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.status.WorkerStatusTracker;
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
    private CsvChunkerService csvChunkerService;
    private PreparedCsvChunkService preparedCsvChunkService;
    private QueryPlannerService queryPlannerService;
    private TaskAssignmentService taskAssignmentService;
    private ApplicationEventPublisher eventPublisher;
    private JobService jobService;

    @BeforeEach
    void setUp() throws Exception {
        LocalFileRegistry localFileRegistry = mock(LocalFileRegistry.class);
        csvChunkerService = mock(CsvChunkerService.class);
        preparedCsvChunkService = mock(PreparedCsvChunkService.class);
        queryPlannerService = mock(QueryPlannerService.class);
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
        jobService = new JobService(localFileRegistry, csvChunkerService, preparedCsvChunkService,
                queryPlannerService, taskAssignmentService, eventPublisher, DataSize.ofBytes(10));

        fileId = UUID.randomUUID();
        Path filePath = Path.of("data.csv");
        CsvSchema schema = new CsvSchema(List.of());
        when(localFileRegistry.require(fileId))
                .thenReturn(new RegisteredLocalFile(fileId, filePath, "data.csv", 20L, 0L, schema));
        when(queryPlannerService.plan(any()))
                .thenReturn(new PlanningResult("SELECT * FROM data", "SELECT * FROM partial_results"));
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
        assertThat(taskAssignmentService.assignNextRemoteTask(UUID.randomUUID())).isPresent();
        verify(eventPublisher).publishEvent(any(LocalWorkAvailableEvent.class));
        verify(preparedCsvChunkService).discard(fileId);
    }

    @Test
    void createJob_reusesCompletedPreparedChunks() {
        ChunkBoundary header = new ChunkBoundary(0, 1);
        ChunkBoundary chunk = new ChunkBoundary(1, 20);
        UUID generationId = UUID.randomUUID();
        StagingChunkId chunkId = new StagingChunkId(fileId, generationId, 0);
        when(preparedCsvChunkService.plan(fileId))
                .thenReturn(java.util.Optional.of(new PreparedCsvChunkPlan(
                        fileId,
                        generationId,
                        header,
                        List.of(chunk),
                        0)));

        Job job = createJob();

        assertThat(job.tasks()).hasSize(1);
        assertThat(job.tasks().getFirst().stagingChunkId()).isEqualTo(chunkId);
        assertThat(job.tasks().getFirst().preparedChunkFile()).isNull();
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


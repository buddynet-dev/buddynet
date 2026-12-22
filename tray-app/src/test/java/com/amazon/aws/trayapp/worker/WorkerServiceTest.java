package com.amazon.aws.trayapp.worker;

import com.amazon.aws.trayapp.instrumentation.TaskMetricsCollector;
import com.amazon.aws.trayapp.registration.client.LocalNodeEndpoint;
import com.amazon.aws.trayapp.registration.client.NodeIdentityService;
import com.amazon.aws.trayapp.registration.dto.HeartbeatResponse;
import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.job.JobService;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.trayapp.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.trayapp.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.trayapp.worker.execution.TaskExecutionService;
import com.amazon.aws.trayapp.worker.assignment.ClaimTaskService;
import com.amazon.aws.trayapp.worker.assignment.RemoteWorkResult;
import com.amazon.aws.trayapp.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.trayapp.worker.processor.LocalTaskProcessor;
import com.amazon.aws.trayapp.worker.processor.RemoteTaskProcessor;
import com.amazon.aws.trayapp.worker.recovery.RemoteTaskReleaseRecovery;
import com.amazon.aws.trayapp.worker.result.QueryResult;
import com.amazon.aws.trayapp.worker.result.QueryResultArtifact;
import com.amazon.aws.trayapp.worker.status.WorkerState;
import com.amazon.aws.trayapp.worker.status.WorkerStatusTracker;
import com.amazon.aws.trayapp.worker.status.WorkerStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkerServiceTest {

    private final String sourceUrl = "http://source:8080";
    private final String localSourceUrl = "http://local:8081";
    private final UUID workerId = UUID.randomUUID();
    private ClaimTaskService claimTaskService;
    private TaskExecutionService taskExecutionService;
    private TaskAssignmentService taskAssignmentService;
    private JobService jobService;
    private NodeIdentityService nodeIdentityService;
    private LocalNodeEndpoint localNodeEndpoint;
    private RemoteTaskProcessor remoteTaskProcessor;
    private RemoteTaskReleaseRecovery taskReleaseRecovery;
    private WorkerStatusTracker workerStatusTracker;
    private WorkerService workerService;

    @BeforeEach
    void setUp() {
        claimTaskService = mock(ClaimTaskService.class);
        taskExecutionService = mock(TaskExecutionService.class);
        taskAssignmentService = mock(TaskAssignmentService.class);
        jobService = mock(JobService.class);
        nodeIdentityService = mock(NodeIdentityService.class);
        when(nodeIdentityService.getNodeId()).thenReturn(workerId);
        localNodeEndpoint = mock(LocalNodeEndpoint.class);
        when(localNodeEndpoint.baseUrl()).thenReturn(localSourceUrl);
        workerStatusTracker = new WorkerStatusTracker();
        TaskMetricsCollector metricsCollector = mock(TaskMetricsCollector.class);
        taskReleaseRecovery = mock(RemoteTaskReleaseRecovery.class);
        LocalTaskProcessor localTaskProcessor = new LocalTaskProcessor(
                taskExecutionService,
                taskAssignmentService,
                jobService,
                workerStatusTracker,
                metricsCollector,
                nodeIdentityService);
        remoteTaskProcessor = new RemoteTaskProcessor(
                claimTaskService,
                taskExecutionService,
                jobService,
                workerStatusTracker,
                metricsCollector,
                taskReleaseRecovery,
                1);
        workerService = new WorkerService(
                localTaskProcessor,
                remoteTaskProcessor,
                jobService,
                workerStatusTracker,
                nodeIdentityService,
                localNodeEndpoint,
                metricsCollector);
        clearInvocations(claimTaskService);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        workerService.destroy();
        remoteTaskProcessor.destroy();
    }

    @Test
    void drainAvailableWork_claimsExecutesAndCompletesLocalTask() {
        LocalTaskAssignment task = localTaskAssignment();
        QueryResult result = queryResult();
        when(jobService.hasRunningJob()).thenReturn(true, true);
        when(taskAssignmentService.assignNextLocalTask(workerId)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.executeLocal(eq(task), any())).thenReturn(result);
        when(taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)).thenReturn(true);

        workerService.drainAvailableWork();

        verify(taskExecutionService).executeLocal(eq(task), any());
        verify(taskAssignmentService).recordTaskResult(task.taskId(), workerId, result);
        assertThat(workerService.status().lastCompletedTaskId()).isEqualTo(task.taskId());
        verifyNoInteractions(claimTaskService);
    }

    @Test
    void drainAvailableWork_localArrowTaskUsesArtifactResult() throws Exception {
        LocalTaskAssignment task = arrowLocalTaskAssignment();
        Path artifactPath = Files.createTempFile("local-worker-result-", ".arrow");
        QueryResultArtifact artifact =
                new QueryResultArtifact(artifactPath, Files.size(artifactPath));
        when(jobService.hasRunningJob()).thenReturn(true, true);
        when(taskAssignmentService.assignNextLocalTask(workerId))
                .thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.executeLocalArrow(eq(task), any()))
                .thenReturn(artifact);
        when(taskAssignmentService.recordTaskArtifact(task.taskId(), workerId, artifact))
                .thenReturn(true);

        try {
            workerService.drainAvailableWork();

            verify(taskExecutionService).executeLocalArrow(eq(task), any());
            verify(taskExecutionService, never()).executeLocal(eq(task), any());
            verify(taskAssignmentService).recordTaskArtifact(task.taskId(), workerId, artifact);
            verify(taskAssignmentService, never()).recordTaskResult(eq(task.taskId()), eq(workerId), any());
            assertThat(workerService.status().lastCompletedTaskId()).isEqualTo(task.taskId());
        } finally {
            Files.deleteIfExists(artifactPath);
        }
    }

    @Test
    void drainAvailableWork_whenLocalArrowCompletionIsRejected_deletesArtifact() throws Exception {
        LocalTaskAssignment task = arrowLocalTaskAssignment();
        Path artifactPath = Files.createTempFile("rejected-local-worker-result-", ".arrow");
        QueryResultArtifact artifact =
                new QueryResultArtifact(artifactPath, Files.size(artifactPath));
        when(jobService.hasRunningJob()).thenReturn(true, true);
        when(taskAssignmentService.assignNextLocalTask(workerId))
                .thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.executeLocalArrow(eq(task), any()))
                .thenReturn(artifact);
        when(taskAssignmentService.recordTaskArtifact(task.taskId(), workerId, artifact))
                .thenReturn(false);

        workerService.drainAvailableWork();

        assertThat(artifactPath).doesNotExist();
        assertThat(workerService.status().lastCompletedTaskId()).isNull();
    }

    @Test
    void drainAvailableWork_whenLocalCompletionIsRejected_doesNotMarkTaskCompleted() {
        LocalTaskAssignment task = localTaskAssignment();
        QueryResult result = queryResult();
        when(jobService.hasRunningJob()).thenReturn(true, true);
        when(taskAssignmentService.assignNextLocalTask(workerId)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.executeLocal(eq(task), any())).thenReturn(result);
        when(taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)).thenReturn(false);

        workerService.drainAvailableWork();

        verify(taskExecutionService).executeLocal(eq(task), any());
        verify(taskAssignmentService).recordTaskResult(task.taskId(), workerId, result);
        assertThat(workerService.status().lastCompletedTaskId()).isNull();
    }

    @Test
    void drainAvailableWork_whenLocalExecutionFails_failsTheJob() {
        LocalTaskAssignment task = localTaskAssignment();
        IllegalStateException failure = new IllegalStateException("boom");
        AtomicBoolean jobRunning = new AtomicBoolean(true);
        when(jobService.hasRunningJob()).thenAnswer(invocation -> jobRunning.get());
        when(taskAssignmentService.assignNextLocalTask(workerId)).thenReturn(Optional.of(task));
        org.mockito.Mockito.doThrow(failure)
                .when(taskExecutionService).executeLocal(eq(task), any());
        org.mockito.Mockito.doAnswer(invocation -> {
            jobRunning.set(false);
            return null;
        }).when(taskAssignmentService).failLocalTask(any(), any(), any());

        workerService.drainAvailableWork();

        verify(taskAssignmentService).failLocalTask(task.jobId(), task.taskId(), "boom");
        assertThat(workerStatusTracker.isRunningTask()).isFalse();
    }

    @Test
    void drainAvailableWork_drainsSameActiveJobSourceUntilNoTaskIsAvailable() throws InterruptedException {
        WorkerTaskAssignment firstTask = workerTaskAssignment();
        WorkerTaskAssignment secondTask = workerTaskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(
                        execution(firstTask),
                        execution(secondTask),
                        new RemoteWorkResult.NoWork());
        when(taskExecutionService.executeRemote(eq(firstTask), any())).thenReturn(result);
        when(taskExecutionService.executeRemote(eq(secondTask), any())).thenReturn(result);
        when(claimTaskService.reportTaskCompleted(sourceUrl, firstTask, result)).thenReturn(true);
        when(claimTaskService.reportTaskCompleted(sourceUrl, secondTask, result)).thenReturn(true);

        workerService.drainAvailableWork();
        verify(claimTaskService, times(3)).pollWork(eq(sourceUrl), any());
        verify(taskExecutionService).executeRemote(eq(firstTask), any());
        verify(taskExecutionService).executeRemote(eq(secondTask), any());
        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
            verify(claimTaskService).reportTaskCompleted(sourceUrl, firstTask, result);
            verify(claimTaskService).reportTaskCompleted(sourceUrl, secondTask, result);
            assertThat(workerService.status().lastCompletedTaskId()).isEqualTo(secondTask.taskId());
        });
    }

    @Test
    void drainAvailableWork_prefetchesNextClaimWhileCurrentTaskExecutes() throws Exception {
        WorkerTaskAssignment task = workerTaskAssignment();
        QueryResult result = queryResult();
        CountDownLatch prefetchStarted = new CountDownLatch(1);
        AtomicInteger claimCount = new AtomicInteger();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.pollWork(eq(sourceUrl), any())).thenAnswer(invocation -> {
            if (claimCount.incrementAndGet() == 1) {
                return execution(task);
            }
            prefetchStarted.countDown();
            return new RemoteWorkResult.NoWork();
        });
        when(taskExecutionService.executeRemote(eq(task), any())).thenAnswer(invocation -> {
            assertThat(prefetchStarted.await(2, TimeUnit.SECONDS)).isTrue();
            return result;
        });
        when(claimTaskService.reportTaskCompleted(sourceUrl, task, result)).thenReturn(true);

        workerService.drainAvailableWork();

        verify(claimTaskService, times(2)).pollWork(eq(sourceUrl), any());
        verify(taskExecutionService).executeRemote(eq(task), any());
    }

    @Test
    void drainAvailableWork_releasesClaimWhenLocalJobAppearsDuringDownload() {
        WorkerTaskAssignment task = workerTaskAssignment();
        AtomicBoolean localJobRunning = new AtomicBoolean();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(jobService.hasRunningJob()).thenAnswer(invocation -> localJobRunning.get());
        when(claimTaskService.pollWork(eq(sourceUrl), any())).thenAnswer(invocation -> {
            localJobRunning.set(true);
            return execution(task);
        });
        workerService.drainAvailableWork();

        verify(taskReleaseRecovery).releaseAsync(sourceUrl, task);
        verify(claimTaskService, never()).releaseTask(sourceUrl, task);
        verify(taskExecutionService).discardRemote(task);
        verify(taskExecutionService, never()).executeRemote(eq(task), any());
    }

    @Test
    void drainAvailableWork_releasesPrefetchedTaskWhenLocalJobAppears() throws Exception {
        WorkerTaskAssignment currentTask = workerTaskAssignment();
        WorkerTaskAssignment prefetchedTask = workerTaskAssignment();
        QueryResult result = queryResult();
        AtomicBoolean localJobRunning = new AtomicBoolean();
        CountDownLatch prefetchStarted = new CountDownLatch(1);
        AtomicInteger claimCount = new AtomicInteger();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(jobService.hasRunningJob()).thenAnswer(invocation -> localJobRunning.get());
        when(claimTaskService.pollWork(eq(sourceUrl), any())).thenAnswer(invocation -> {
            if (claimCount.incrementAndGet() == 1) {
                return execution(currentTask);
            }
            prefetchStarted.countDown();
            return execution(prefetchedTask);
        });
        when(taskExecutionService.executeRemote(eq(currentTask), any())).thenAnswer(invocation -> {
            assertThat(prefetchStarted.await(2, TimeUnit.SECONDS)).isTrue();
            localJobRunning.set(true);
            return result;
        });
        when(claimTaskService.reportTaskCompleted(sourceUrl, currentTask, result)).thenReturn(true);
        workerService.drainAvailableWork();

        verify(taskExecutionService).executeRemote(eq(currentTask), any());
        verify(taskExecutionService, never()).executeRemote(eq(prefetchedTask), any());
        verify(taskReleaseRecovery).releaseAsync(sourceUrl, prefetchedTask);
        verify(claimTaskService, never()).releaseTask(sourceUrl, prefetchedTask);
        verify(taskExecutionService).discardRemote(prefetchedTask);
    }

    @Test
    void drainAvailableWork_doesNotBlockWhenReportsAreSlow() throws Exception {
        WorkerTaskAssignment firstTask = workerTaskAssignment();
        WorkerTaskAssignment secondTask = workerTaskAssignment();
        WorkerTaskAssignment thirdTask = workerTaskAssignment();
        QueryResult result = queryResult();
        CountDownLatch releaseReports = new CountDownLatch(1);
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(
                        execution(firstTask),
                        execution(secondTask),
                        execution(thirdTask),
                        new RemoteWorkResult.NoWork());
        when(taskExecutionService.executeRemote(any(), any())).thenReturn(result);
        when(claimTaskService.reportTaskCompleted(eq(sourceUrl), any(), eq(result)))
                .thenAnswer(invocation -> {
                    releaseReports.await(2, TimeUnit.SECONDS);
                    return true;
                });

        ExecutorService drainExecutor = Executors.newSingleThreadExecutor();
        try {
            Future<?> drain = drainExecutor.submit(workerService::drainAvailableWork);

            drain.get(2, TimeUnit.SECONDS);

            verify(claimTaskService, times(4)).pollWork(eq(sourceUrl), any());
            verify(taskExecutionService).executeRemote(eq(firstTask), any());
            verify(taskExecutionService).executeRemote(eq(secondTask), any());
            verify(taskExecutionService).executeRemote(eq(thirdTask), any());
            releaseReports.countDown();
            await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                    verify(claimTaskService, times(3))
                            .reportTaskCompleted(eq(sourceUrl), any(), eq(result)));
        } finally {
            releaseReports.countDown();
            drainExecutor.shutdownNow();
        }
    }

    @Test
    void drainAvailableWork_reportsRemoteResultsInParallelWhenConfigured() throws Exception {
        RemoteTaskProcessor parallelProcessor = new RemoteTaskProcessor(
                claimTaskService,
                taskExecutionService,
                jobService,
                workerStatusTracker,
                mock(TaskMetricsCollector.class),
                taskReleaseRecovery,
                2);
        WorkerTaskAssignment firstTask = workerTaskAssignment();
        WorkerTaskAssignment secondTask = workerTaskAssignment();
        QueryResult result = queryResult();
        CountDownLatch reportsStarted = new CountDownLatch(2);
        CountDownLatch releaseReports = new CountDownLatch(1);
        var sourcePollingQueue =
                new com.amazon.aws.trayapp.worker.discovery.SourcePollingQueue();
        sourcePollingQueue.merge(List.of(sourceUrl), null);
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(
                        execution(firstTask),
                        execution(secondTask),
                        new RemoteWorkResult.NoWork());
        when(taskExecutionService.executeRemote(any(), any())).thenReturn(result);
        when(claimTaskService.reportTaskCompleted(eq(sourceUrl), any(), eq(result)))
                .thenAnswer(invocation -> {
                    reportsStarted.countDown();
                    releaseReports.await(2, TimeUnit.SECONDS);
                    return true;
                });

        try {
            parallelProcessor.drainAvailableTasks(
                    sourcePollingQueue,
                    new com.amazon.aws.trayapp.instrumentation.PhaseStats());

            assertThat(reportsStarted.await(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseReports.countDown();
            parallelProcessor.destroy();
        }

        await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                verify(claimTaskService, times(2))
                        .reportTaskCompleted(eq(sourceUrl), any(), eq(result)));
    }

    @Test
    void drainAvailableWork_whenRemoteCompletionIsRejected_doesNotMarkTaskCompleted() throws InterruptedException {
        WorkerTaskAssignment task = workerTaskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(execution(task), new RemoteWorkResult.NoWork());
        when(taskExecutionService.executeRemote(eq(task), any())).thenReturn(result);
        when(claimTaskService.reportTaskCompleted(sourceUrl, task, result)).thenReturn(false);

        workerService.drainAvailableWork();
        verify(taskExecutionService).executeRemote(eq(task), any());
        await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                verify(claimTaskService).reportTaskCompleted(sourceUrl, task, result));
        assertThat(workerService.status().lastCompletedTaskId()).isNull();
    }

    @Test
    void drainAvailableWork_prefersLocalTaskOverWorkerTaskAssignment() {
        LocalTaskAssignment task = localTaskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(jobService.hasRunningJob()).thenReturn(true);
        when(taskAssignmentService.assignNextLocalTask(workerId)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.executeLocal(eq(task), any())).thenReturn(result);
        when(taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)).thenReturn(true);

        workerService.drainAvailableWork();

        verify(taskAssignmentService, atLeastOnce()).assignNextLocalTask(workerId);
        verify(claimTaskService, never()).pollWork(eq(sourceUrl), any());
    }

    @Test
    void status_initiallyReportsEnabledIdleWorker() {
        WorkerStatus status = workerService.status();

        assertThat(status.enabled()).isTrue();
        assertThat(status.state()).isEqualTo(WorkerState.IDLE);
        assertThat(status.currentTaskId()).isNull();
        assertThat(status.currentSourceNode()).isNull();
        assertThat(status.lastCompletedTaskId()).isNull();
        assertThat(status.lastError()).isNull();
    }

    @Test
    void drainAvailableWork_whenWorkerDisabled_doesNotClaimWork() {
        workerService.setWorkerEnabled(false);
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));

        workerService.drainAvailableWork();

        assertThat(workerService.status().enabled()).isFalse();
        verifyNoInteractions(claimTaskService);
        verifyNoInteractions(taskAssignmentService);
    }

    @Test
    void handleHeartbeat_emptySourceListKeepsPollingKnownSource() {
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(new RemoteWorkResult.NoWork());
        workerService.drainAvailableWork();
        clearInvocations(claimTaskService);

        workerService.handleHeartbeat(heartbeatResponse(List.of()));
        workerService.drainAvailableWork();

        verify(claimTaskService).pollWork(eq(sourceUrl), any());
        verify(claimTaskService, never()).invalidateSource(sourceUrl);
    }

    @Test
    void handleHeartbeat_nullResponseKeepsPollingKnownSource() {
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(new RemoteWorkResult.NoWork());
        workerService.drainAvailableWork();
        clearInvocations(claimTaskService);

        workerService.handleHeartbeat(null);
        workerService.drainAvailableWork();

        verify(claimTaskService).pollWork(eq(sourceUrl), any());
        verify(claimTaskService, never()).invalidateSource(sourceUrl);
    }

    @Test
    void handleHeartbeat_addsNewSourcesWithoutRemovingKnownSources() {
        String secondSourceUrl = "http://second-source:8080";
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        workerService.handleHeartbeat(heartbeatResponse(List.of(secondSourceUrl)));
        when(claimTaskService.pollWork(any(), any()))
                .thenReturn(new RemoteWorkResult.NoWork());

        workerService.drainAvailableWork();

        verify(claimTaskService).pollWork(eq(sourceUrl), any());
        verify(claimTaskService).pollWork(eq(secondSourceUrl), any());
    }

    @Test
    void handleHeartbeat_doesNotPollOrInvalidateLocalSourceUrl() {
        workerService.handleHeartbeat(heartbeatResponse(List.of(localSourceUrl)));

        workerService.drainAvailableWork();
        workerService.handleHeartbeat(heartbeatResponse(List.of()));

        verifyNoInteractions(claimTaskService);
    }

    @Test
    void drainAvailableWork_retiresSourceOnlyAfterDirectTerminalResponse() {
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(new RemoteWorkResult.SourceUnavailable());

        workerService.drainAvailableWork();
        workerService.drainAvailableWork();

        verify(claimTaskService).invalidateSource(sourceUrl);
        verify(claimTaskService).pollWork(eq(sourceUrl), any());
    }

    private static LocalTaskAssignment localTaskAssignment() {
        return new LocalTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                new ChunkBoundary(1, 10),
                null,
                executionPlan());
    }

    private static LocalTaskAssignment arrowLocalTaskAssignment() {
        return new LocalTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                new ChunkBoundary(1, 10),
                null,
                new TaskExecutionPlan(
                        "SELECT * FROM input_table",
                        schema(),
                        ResultTransportFormat.ARROW_IPC_STREAM));
    }

    @Test
    void remoteArrowTask_usesArtifactPathAndDeletesAfterReport() throws Exception {
        WorkerTaskAssignment task = arrowWorkerTaskAssignment();
        Path artifactPath = Files.createTempFile("worker-result-", ".arrow");
        QueryResultArtifact artifact =
                new QueryResultArtifact(artifactPath, Files.size(artifactPath));
        when(jobService.hasRunningJob()).thenReturn(false);
        when(claimTaskService.pollWork(eq(sourceUrl), any()))
                .thenReturn(execution(task))
                .thenReturn(new RemoteWorkResult.NoWork());
        when(taskExecutionService.executeRemoteArrow(eq(task), any()))
                .thenReturn(artifact);
        when(claimTaskService.reportTaskArtifact(sourceUrl, task, artifact))
                .thenReturn(true);

        var sourcePollingQueue =
                new com.amazon.aws.trayapp.worker.discovery.SourcePollingQueue();
        sourcePollingQueue.merge(List.of(sourceUrl), null);
        remoteTaskProcessor.drainAvailableTasks(
                sourcePollingQueue,
                new com.amazon.aws.trayapp.instrumentation.PhaseStats());

        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
            verify(claimTaskService).reportTaskArtifact(sourceUrl, task, artifact);
            assertThat(artifactPath).doesNotExist();
        });
        verify(taskExecutionService).executeRemoteArrow(eq(task), any());
        verify(taskExecutionService, never()).executeRemote(eq(task), any());
    }

    private static WorkerTaskAssignment workerTaskAssignment() {
        return new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                executionPlan(),
                Path.of("chunk.csv"),
                null,
                true);
    }

    private static WorkerTaskAssignment arrowWorkerTaskAssignment() {
        return new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                new TaskExecutionPlan(
                        "SELECT * FROM input_table",
                        schema(),
                        ResultTransportFormat.ARROW_IPC_STREAM),
                Path.of("chunk.csv"),
                null,
                true);
    }

    private static TaskExecutionPlan executionPlan() {
        return new TaskExecutionPlan(
                "SELECT * FROM input_table",
                schema(),
                ResultTransportFormat.QUERY_RESULT_JSON);
    }

    private static RemoteWorkResult.Execution execution(
            WorkerTaskAssignment task) {
        return new RemoteWorkResult.Execution(task);
    }

    private static HeartbeatResponse heartbeatResponse(List<String> sourceUrls) {
        return new HeartbeatResponse(
                true,
                UUID.randomUUID(),
                Instant.now(),
                sourceUrls);
    }

    private static QueryResult queryResult() {
        return new QueryResult(
                List.of("total_sales"),
                List.of("BIGINT"),
                List.of(List.of(30)));
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")));
    }
}


package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.registration.dto.HeartbeatResponse;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.task.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.TaskAssignmentService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkerServiceTest {

    private final String sourceUrl = "http://source:8080";
    private final UUID workerId = UUID.randomUUID();
    private ClaimTaskService claimTaskService;
    private TaskExecutionService taskExecutionService;
    private TaskAssignmentService taskAssignmentService;
    private JobService jobService;
    private WorkerService workerService;

    @BeforeEach
    void setUp() {
        claimTaskService = mock(ClaimTaskService.class);
        taskExecutionService = mock(TaskExecutionService.class);
        taskAssignmentService = mock(TaskAssignmentService.class);
        jobService = mock(JobService.class);
        workerService = new WorkerService(claimTaskService, taskExecutionService, taskAssignmentService, jobService, workerId);
    }

    @Test
    void pullAndExecuteRemoteTask_whenNoSources_doesNothing() {
        workerService.pullAndExecuteRemoteTask();

        verifyNoInteractions(claimTaskService);
    }

    @Test
    void pullAndExecuteRemoteTask_claimsExecutesAndReportsCompleteFromAllRemoteSources() {
        String otherSourceUrl = "http://other-source:8080";
        TaskAssignmentResponse firstTask = taskAssignment();
        TaskAssignmentResponse secondTask = taskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl, otherSourceUrl)));
        when(claimTaskService.claimTask(sourceUrl)).thenReturn(Optional.of(firstTask), Optional.empty());
        when(claimTaskService.claimTask(otherSourceUrl)).thenReturn(Optional.of(secondTask), Optional.empty());
        when(taskExecutionService.execute(firstTask)).thenReturn(result);
        when(taskExecutionService.execute(secondTask)).thenReturn(result);

        workerService.pullAndExecuteRemoteTask();

        verify(taskExecutionService).execute(firstTask);
        verify(taskExecutionService).execute(secondTask);
        verify(claimTaskService).reportTaskCompleted(sourceUrl, firstTask, result);
        verify(claimTaskService).reportTaskCompleted(otherSourceUrl, secondTask, result);
    }

    @Test
    void pullAndExecuteRemoteTask_whenSourceHasNoTask_doesNothing() {
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.claimTask(sourceUrl)).thenReturn(Optional.empty());

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService).claimTask(sourceUrl);
        verifyNoInteractions(taskExecutionService);
    }

    @Test
    void pullAndExecuteRemoteTask_triesRemainingSourcesWhenOneSourceHasNoTask() {
        String emptySourceUrl = "http://empty-source:8080";
        TaskAssignmentResponse task = taskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(emptySourceUrl, sourceUrl)));
        when(claimTaskService.claimTask(emptySourceUrl)).thenReturn(Optional.empty());
        when(claimTaskService.claimTask(sourceUrl)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.execute(task)).thenReturn(result);

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService).claimTask(emptySourceUrl);
        verify(claimTaskService, times(2)).claimTask(sourceUrl);
        verify(taskExecutionService).execute(task);
    }

    @Test
    void pullAndExecuteRemoteTask_drainsSameSourceUntilNoTaskIsAvailable() {
        TaskAssignmentResponse firstTask = taskAssignment();
        TaskAssignmentResponse secondTask = taskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.claimTask(sourceUrl))
                .thenReturn(Optional.of(firstTask), Optional.of(secondTask), Optional.empty());
        when(taskExecutionService.execute(firstTask)).thenReturn(result);
        when(taskExecutionService.execute(secondTask)).thenReturn(result);

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService, times(3)).claimTask(sourceUrl);
        verify(taskExecutionService).execute(firstTask);
        verify(taskExecutionService).execute(secondTask);
        verify(claimTaskService).reportTaskCompleted(sourceUrl, firstTask, result);
        verify(claimTaskService).reportTaskCompleted(sourceUrl, secondTask, result);
    }

    @Test
    void pullAndExecuteRemoteTask_finishesCurrentBatchBeforeUsingNewHeartbeatSources() {
        String otherSourceUrl = "http://other-source:8080";
        String newSourceUrl = "http://new-source:8080";
        TaskAssignmentResponse firstTask = taskAssignment();
        TaskAssignmentResponse secondTask = taskAssignment();
        TaskAssignmentResponse newTask = taskAssignment();
        QueryResult result = queryResult();
        AtomicBoolean refreshed = new AtomicBoolean(false);
        AtomicBoolean sourceClaimed = new AtomicBoolean(false);
        AtomicBoolean otherSourceClaimed = new AtomicBoolean(false);
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl, otherSourceUrl)));
        when(claimTaskService.claimTask(sourceUrl)).thenAnswer(invocation -> {
            if (!sourceClaimed.compareAndSet(false, true)) {
                return Optional.empty();
            }
            if (refreshed.compareAndSet(false, true)) {
                workerService.handleHeartbeat(heartbeatResponse(List.of(newSourceUrl)));
            }
            return Optional.of(firstTask);
        });
        when(claimTaskService.claimTask(otherSourceUrl)).thenAnswer(invocation -> {
            if (!otherSourceClaimed.compareAndSet(false, true)) {
                return Optional.empty();
            }
            if (refreshed.compareAndSet(false, true)) {
                workerService.handleHeartbeat(heartbeatResponse(List.of(newSourceUrl)));
            }
            return Optional.of(secondTask);
        });
        when(claimTaskService.claimTask(newSourceUrl)).thenReturn(Optional.of(newTask), Optional.empty());
        when(taskExecutionService.execute(firstTask)).thenReturn(result);
        when(taskExecutionService.execute(secondTask)).thenReturn(result);
        when(taskExecutionService.execute(newTask)).thenReturn(result);

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService, times(2)).claimTask(sourceUrl);
        verify(claimTaskService, times(2)).claimTask(otherSourceUrl);
        verify(claimTaskService, never()).claimTask(newSourceUrl);

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService, times(2)).claimTask(newSourceUrl);
    }

    @Test
    void pullAndExecuteRemoteTask_stopsBatchWhenLocalJobStarts() {
        TaskAssignmentResponse task = taskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl, "http://other-source:8080")));
        when(jobService.hasRunningJob()).thenReturn(false, false, true);
        when(claimTaskService.claimTask(anyString())).thenReturn(Optional.of(task));
        when(taskExecutionService.execute(task)).thenReturn(result);

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService, times(1)).claimTask(anyString());
    }

    @Test
    void pullAndExecuteRemoteTask_whenExecutionFails_throws() {
        TaskAssignmentResponse task = taskAssignment();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.claimTask(sourceUrl)).thenReturn(Optional.of(task));
        org.mockito.Mockito.doThrow(new IllegalStateException("boom"))
                .when(taskExecutionService).execute(task);

        assertThatThrownBy(() -> workerService.pullAndExecuteRemoteTask())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("boom");
        verify(taskExecutionService).execute(task);
        verify(claimTaskService, never()).reportTaskCompleted(eq(sourceUrl), eq(task), any());
    }

    @Test
    void drainAvailableWork_claimsExecutesAndCompletesLocalTask() {
        TaskAssignmentResponse task = taskAssignment();
        QueryResult result = queryResult();
        when(jobService.hasRunningJob()).thenReturn(true, true);
        when(taskAssignmentService.assignNextTask(workerId)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.execute(task)).thenReturn(result);
        when(taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)).thenReturn(true);

        workerService.drainAvailableWork();

        verify(taskExecutionService).execute(task);
        verify(taskAssignmentService).recordTaskResult(task.taskId(), workerId, result);
        verifyNoInteractions(claimTaskService);
    }

    @Test
    void drainAvailableWork_whenLocalExecutionFails_throws() {
        TaskAssignmentResponse task = taskAssignment();
        when(jobService.hasRunningJob()).thenReturn(true);
        when(taskAssignmentService.assignNextTask(workerId)).thenReturn(Optional.of(task));
        org.mockito.Mockito.doThrow(new IllegalStateException("boom"))
                .when(taskExecutionService).execute(task);

        assertThatThrownBy(() -> workerService.drainAvailableWork())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("boom");
    }

    @Test
    void drainAvailableWork_prefersLocalTaskOverRemoteTask() {
        TaskAssignmentResponse task = taskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(jobService.hasRunningJob()).thenReturn(true);
        when(taskAssignmentService.assignNextTask(workerId)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.execute(task)).thenReturn(result);
        when(taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)).thenReturn(true);

        workerService.drainAvailableWork();

        verify(taskAssignmentService, atLeastOnce()).assignNextTask(workerId);
        verify(claimTaskService, never()).claimTask(sourceUrl);
    }

    @Test
    void clearPendingHeartbeatSources_clearsNextRemoteSources() {
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));

        workerService.clearPendingHeartbeatSources();

        workerService.pullAndExecuteRemoteTask();

        verifyNoInteractions(claimTaskService);
    }

    @Test
    void handleHeartbeat_whenResponseHasSources_updatesNextRemoteSources() {
        TaskAssignmentResponse task = taskAssignment();
        QueryResult result = queryResult();
        HeartbeatResponse response = heartbeatResponse(List.of(sourceUrl));
        when(claimTaskService.claimTask(sourceUrl)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.execute(task)).thenReturn(result);

        workerService.handleHeartbeat(response);

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService, times(2)).claimTask(sourceUrl);
        verify(taskExecutionService).execute(task);
    }

    @Test
    void handleHeartbeat_whenResponseIsMissing_clearsNextRemoteSources() {
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));

        workerService.handleHeartbeat(null);

        workerService.pullAndExecuteRemoteTask();

        verifyNoInteractions(claimTaskService);
    }

    @Test
    void handleHeartbeat_replacesOldNextRemoteSources() {
        TaskAssignmentResponse task = taskAssignment();
        QueryResult result = queryResult();
        String newSourceUrl = "http://new-source:8080";
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        workerService.handleHeartbeat(heartbeatResponse(List.of(newSourceUrl)));
        when(claimTaskService.claimTask(newSourceUrl)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.execute(task)).thenReturn(result);

        workerService.pullAndExecuteRemoteTask();

        verify(claimTaskService, times(2)).claimTask(newSourceUrl);
        verify(claimTaskService, never()).claimTask(sourceUrl);
    }

    private static TaskAssignmentResponse taskAssignment() {
        return new TaskAssignmentResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                10,
                "SELECT * FROM input_table",
                "data.csv");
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
}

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

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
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
    void drainAvailableWork_drainsSameRemoteSourceUntilNoTaskIsAvailable() {
        TaskAssignmentResponse firstTask = taskAssignment();
        TaskAssignmentResponse secondTask = taskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(claimTaskService.claimTask(sourceUrl))
                .thenReturn(Optional.of(firstTask), Optional.of(secondTask), Optional.empty());
        when(taskExecutionService.execute(firstTask)).thenReturn(result);
        when(taskExecutionService.execute(secondTask)).thenReturn(result);

        workerService.drainAvailableWork();

        verify(claimTaskService, times(3)).claimTask(sourceUrl);
        verify(taskExecutionService).execute(firstTask);
        verify(taskExecutionService).execute(secondTask);
        verify(claimTaskService).reportTaskCompleted(sourceUrl, firstTask, result);
        verify(claimTaskService).reportTaskCompleted(sourceUrl, secondTask, result);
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
    void status_initiallyReportsEnabledIdleWorker() {
        WorkerStatus status = workerService.status();

        assertThat(status.enabled()).isTrue();
        assertThat(status.state()).isEqualTo("IDLE");
        assertThat(status.currentTaskId()).isNull();
        assertThat(status.currentSourceNode()).isNull();
        assertThat(status.lastCompletedTaskId()).isNull();
        assertThat(status.lastError()).isNull();
    }

    @Test
    void drainAvailableWork_whenWorkerDisabled_doesNotClaimWork() {
        workerService.setEnabled(false);
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));

        workerService.drainAvailableWork();

        assertThat(workerService.status().enabled()).isFalse();
        verifyNoInteractions(claimTaskService);
        verifyNoInteractions(taskAssignmentService);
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

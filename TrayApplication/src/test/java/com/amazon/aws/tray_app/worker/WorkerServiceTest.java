package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.registration.dto.HeartbeatResponse;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.source.task.TaskAssignmentService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeastOnce;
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
        LocalTaskAssignment task = localTaskAssignment();
        QueryResult result = queryResult();
        when(jobService.hasRunningJob()).thenReturn(true, true);
        when(taskAssignmentService.assignNextLocalTask(workerId)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.execute(task)).thenReturn(result);
        when(taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)).thenReturn(true);

        workerService.drainAvailableWork();

        verify(taskExecutionService).execute(task);
        verify(taskAssignmentService).recordTaskResult(task.taskId(), workerId, result);
        verifyNoInteractions(claimTaskService);
    }

    @Test
    void drainAvailableWork_whenLocalExecutionFails_throws() {
        LocalTaskAssignment task = localTaskAssignment();
        when(jobService.hasRunningJob()).thenReturn(true);
        when(taskAssignmentService.assignNextLocalTask(workerId)).thenReturn(Optional.of(task));
        org.mockito.Mockito.doThrow(new IllegalStateException("boom"))
                .when(taskExecutionService).execute(task);

        assertThatThrownBy(() -> workerService.drainAvailableWork())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("boom");
    }

    @Test
    void drainAvailableWork_prefersLocalTaskOverRemoteTask() {
        LocalTaskAssignment task = localTaskAssignment();
        QueryResult result = queryResult();
        workerService.handleHeartbeat(heartbeatResponse(List.of(sourceUrl)));
        when(jobService.hasRunningJob()).thenReturn(true);
        when(taskAssignmentService.assignNextLocalTask(workerId)).thenReturn(Optional.of(task), Optional.empty());
        when(taskExecutionService.execute(task)).thenReturn(result);
        when(taskAssignmentService.recordTaskResult(task.taskId(), workerId, result)).thenReturn(true);

        workerService.drainAvailableWork();

        verify(taskAssignmentService, atLeastOnce()).assignNextLocalTask(workerId);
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

    private static LocalTaskAssignment localTaskAssignment() {
        return new LocalTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 1),
                new ChunkBoundary(1, 10),
                schema(),
                "SELECT * FROM input_table");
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

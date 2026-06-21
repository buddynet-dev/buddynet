package com.amazon.aws.tray_app.worker.recovery;

import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.tray_app.worker.assignment.ClaimTaskService;
import com.amazon.aws.tray_app.worker.assignment.TaskReleaseOutcome;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RemoteTaskReleaseRecoveryTest {

    private final ClaimTaskService claimTaskService = mock(ClaimTaskService.class);
    private final RemoteTaskReleaseRecovery recovery = new RemoteTaskReleaseRecovery(claimTaskService);

    @AfterEach
    void tearDown() throws InterruptedException {
        recovery.destroy();
    }

    @Test
    void releaseAsync_whenTransientFailuresOccur_retriesUntilSuccessful() {
        WorkerTaskAssignment task = task();
        String sourceUrl = "http://source:8080";
        when(claimTaskService.releaseTask(sourceUrl, task))
                .thenReturn(
                        TaskReleaseOutcome.RETRYABLE_FAILURE,
                        TaskReleaseOutcome.RETRYABLE_FAILURE,
                        TaskReleaseOutcome.RELEASED);

        assertTimeout(Duration.ofMillis(100), () -> recovery.releaseAsync(sourceUrl, task));

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(claimTaskService, times(3)).releaseTask(sourceUrl, task));
    }

    @Test
    void releaseAsync_doesNotWaitForReleaseRequest() throws InterruptedException {
        WorkerTaskAssignment task = task();
        String sourceUrl = "http://source:8080";
        CountDownLatch requestStarted = new CountDownLatch(1);
        CountDownLatch finishRequest = new CountDownLatch(1);
        when(claimTaskService.releaseTask(sourceUrl, task)).thenAnswer(invocation -> {
            requestStarted.countDown();
            finishRequest.await(2, TimeUnit.SECONDS);
            return TaskReleaseOutcome.RELEASED;
        });

        assertTimeout(Duration.ofMillis(100), () -> recovery.releaseAsync(sourceUrl, task));

        assertThat(requestStarted.await(1, TimeUnit.SECONDS)).isTrue();
        finishRequest.countDown();
    }

    @Test
    void releaseAsync_whenAllAttemptsFail_stopsAfterThreeAttempts() {
        WorkerTaskAssignment task = task();
        String sourceUrl = "http://source:8080";
        when(claimTaskService.releaseTask(sourceUrl, task))
                .thenReturn(TaskReleaseOutcome.RETRYABLE_FAILURE);

        recovery.releaseAsync(sourceUrl, task);

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(claimTaskService, times(3)).releaseTask(sourceUrl, task));
    }

    @Test
    void releaseAsync_whenSourceRejects_doesNotRetry() {
        WorkerTaskAssignment task = task();
        String sourceUrl = "http://source:8080";
        when(claimTaskService.releaseTask(sourceUrl, task)).thenReturn(TaskReleaseOutcome.REJECTED);

        recovery.releaseAsync(sourceUrl, task);

        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(claimTaskService).releaseTask(sourceUrl, task));
    }

    private WorkerTaskAssignment task() {
        return new WorkerTaskAssignment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                new TaskExecutionPlan(
                        "SELECT * FROM input_table",
                        new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT"))),
                        ResultTransportFormat.QUERY_RESULT_JSON),
                Path.of("data.csv"),
                null,
                true);
    }
}

package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.model.TaskStatus;
import com.amazon.aws.tray_app.source.task.result.ResultMergeService;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationEventPublisher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskResultRecorderTest {

    @TempDir
    Path tempDir;

    @Test
    void arrowArtifact_isRecordedDirectlyAndDeleted() throws Exception {
        UUID jobId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        Task task = new Task(
                UUID.randomUUID(),
                new ChunkBoundary(0, 10),
                "SELECT * FROM input_table",
                null,
                null,
                false);
        task.markAssigned(workerId, Instant.now(), false);
        Path artifactPath = Files.writeString(
                tempDir.resolve("partial.arrow"),
                "test-artifact");
        QueryResultArtifact artifact = new QueryResultArtifact(
                artifactPath,
                Files.size(artifactPath));

        ResultMergeService resultMergeService = mock(ResultMergeService.class);
        TaskAssignmentService assignmentService = mock(TaskAssignmentService.class);
        when(assignmentService.isActiveJob(jobId)).thenReturn(true);
        when(assignmentService.completedJob(jobId, 0)).thenReturn(Optional.empty());
        when(resultMergeService.addPartialResult(
                jobId,
                task.taskId(),
                artifact)).thenReturn(true);
        when(resultMergeService.partialResultCount()).thenReturn(0);

        TaskResultRecorder recorder = new TaskResultRecorder(
                resultMergeService,
                mock(ApplicationEventPublisher.class),
                mock(JobBenchmarkReporter.class));
        try {
            recorder.recordAsync(
                    new PendingTaskResult(jobId, task, workerId, artifact),
                    assignmentService);

            await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
                assertThat(artifactPath).doesNotExist();
                assertThat(task.status()).isEqualTo(TaskStatus.COMPLETED);
            });
            verify(resultMergeService).addPartialResult(
                    jobId,
                    task.taskId(),
                    artifact);
        } finally {
            recorder.destroy();
        }
    }
}

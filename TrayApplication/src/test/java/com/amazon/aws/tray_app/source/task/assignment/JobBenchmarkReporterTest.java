package com.amazon.aws.tray_app.source.task.assignment;

import com.amazon.aws.tray_app.instrumentation.BenchmarkConditions;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.benchmark.BaselineBenchmarkService;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.model.Task;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class JobBenchmarkReporterTest {

    @Test
    void recordJobComplete_reportsLastAssignmentLocationForEachTask() {
        Task localTask = task();
        localTask.markAssigned(UUID.randomUUID(), Instant.now(), true);
        Task remoteTask = task();
        remoteTask.markAssigned(UUID.randomUUID(), Instant.now(), false);
        Job job = new Job(
                UUID.randomUUID(),
                Path.of("data.csv"),
                new ChunkBoundary(0, 10),
                schema(),
                "SELECT SUM(value) FROM partial_results",
                ResultTransportFormat.QUERY_RESULT_JSON,
                JobStatus.RUNNING,
                List.of(localTask, remoteTask),
                256L * 1024 * 1024);
        TaskMetricsCollector metricsCollector = mock(TaskMetricsCollector.class);
        JobBenchmarkReporter reporter = new JobBenchmarkReporter(
                metricsCollector,
                mock(BaselineBenchmarkService.class));

        reporter.recordJobComplete(job, 2);

        ArgumentCaptor<BenchmarkConditions> conditions =
                ArgumentCaptor.forClass(BenchmarkConditions.class);
        verify(metricsCollector).recordJobComplete(conditions.capture(), anyLong(), anyLong());
        assertThat(conditions.getValue().localTasks()).isEqualTo(1);
        assertThat(conditions.getValue().remoteTasks()).isEqualTo(1);
    }

    private static Task task() {
        return new Task(
                UUID.randomUUID(),
                new ChunkBoundary(10, 20),
                "SELECT value FROM input_table",
                null,
                null,
                false);
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("value", "INTEGER")));
    }
}

package com.amazon.aws.trayapp.source.job;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.task.model.Task;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobTest {

    @Test
    void tasks_returnsUnmodifiableTaskList() {
        Job job = jobWithTasks(task(0, 10), task(10, 20));

        assertThat(job.tasks()).hasSize(2);
        assertThatThrownBy(() -> job.tasks().add(task(20, 30)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void markCompleted_updatesJobStatus() {
        Job job = jobWithTasks(task(0, 10));

        job.markCompleted();

        assertThat(job.status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void markFailed_updatesJobStatusAndKeepsTheReason() {
        Job job = jobWithTasks(task(0, 10));

        job.markFailed("bad cell on line 7");

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.failureReason()).isEqualTo("bad cell on line 7");
    }

    private static Job jobWithTasks(Task... tasks) {
        return new Job(UUID.randomUUID(), Path.of("data.csv"), new ChunkBoundary(0, 1), schema(), "SELECT * FROM data",
                ResultTransportFormat.QUERY_RESULT_JSON, JobStatus.RUNNING, List.of(tasks), 0);
    }

    private static Task task(long startByte, long endByte) {
        return new Task(
                UUID.randomUUID(),
                new ChunkBoundary(startByte, endByte),
                "SELECT * FROM data",
                null,
                null,
                false);
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")));
    }
}


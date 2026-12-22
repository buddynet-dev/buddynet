package com.amazon.aws.trayapp.source.task.transfer;

import com.amazon.aws.trayapp.source.query.dto.ResultTransportFormat;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvDialect;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.trayapp.source.task.dto.TaskExecutionPlan;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimedTaskChunkHeadersTest {

    @Test
    void roundTripsTheCsvDialect() {
        TaskAssignmentResponse task = task(new CsvDialect("\t", "'", "\\", "%d.%m.%Y", null));

        HttpHeaders headers = ClaimedTaskChunkHeaders.from(task);

        assertThat(ClaimedTaskChunkHeaders.toTaskAssignment(headers)).isEqualTo(task);
    }

    @Test
    void readsHeadersFromNodesThatDoNotSendADialect() {
        HttpHeaders headers = ClaimedTaskChunkHeaders.from(task(CsvDialect.DEFAULT));
        headers.remove(ClaimedTaskChunkHeaders.CSV_DIALECT);

        assertThat(ClaimedTaskChunkHeaders.toTaskAssignment(headers).executionPlan().schema().dialect())
                .isEqualTo(CsvDialect.DEFAULT);
    }

    private static TaskAssignmentResponse task(CsvDialect dialect) {
        return new TaskAssignmentResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                new TaskExecutionPlan(
                        "SELECT * FROM input_table",
                        new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")), dialect),
                        ResultTransportFormat.ARROW_IPC_STREAM),
                null);
    }
}

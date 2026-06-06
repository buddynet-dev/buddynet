package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClaimTaskServiceTest {

    private final UUID workerId = UUID.randomUUID();
    private WireMockServer source;
    private ClaimTaskService claimTaskService;

    @BeforeEach
    void setUp() {
        source = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        source.start();
        NodeIdentityService nodeIdentityService = mock(NodeIdentityService.class);
        when(nodeIdentityService.getNodeId()).thenReturn(workerId);
        claimTaskService = new ClaimTaskService(nodeIdentityService, 2000, 30000);
    }

    @AfterEach
    void tearDown() {
        source.stop();
    }

    @Test
    void claimAndDownloadTask_whenSourceReturnsTask_returnsTaskAssignment() throws Exception {
        TaskAssignmentResponse task = taskAssignment();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/poll"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(taskJson(task))));
        source.stubFor(get(urlPathMatching("/jobs/tasks/" + task.taskId() + "/chunk"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withBody("id\n1\n")));

        Optional<WorkerTaskAssignment> assignment = claimTaskService.claimAndDownloadTask(source.baseUrl());

        assertThat(assignment).isPresent();
        assertThat(assignment.get().taskId()).isEqualTo(task.taskId());
        assertThat(Files.readString(assignment.get().chunkFile())).isEqualTo("id\n1\n");
        assertThat(assignment.get().pollNanos()).isGreaterThan(0);
        assertThat(assignment.get().downloadNanos()).isGreaterThan(0);
        assertThat(assignment.get().downloadedBytes()).isEqualTo(5);
        Files.deleteIfExists(assignment.get().chunkFile());
    }

    @Test
    void claimAndDownloadTask_whenSourceHasNoTask_returnsEmpty() {
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/poll"))
                .willReturn(aResponse().withStatus(204)));

        assertThat(claimTaskService.claimAndDownloadTask(source.baseUrl())).isEmpty();
    }

    @Test
    void reportTaskCompleted_sendsWorkerIdToSource() {
        WorkerTaskAssignment task = workerTaskAssignment();
        source.stubFor(post(urlPathMatching("/jobs/tasks/" + task.taskId() + "/complete"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse().withStatus(200)));

        boolean completed = claimTaskService.reportTaskCompleted(source.baseUrl(), task, queryResult());

        assertThat(completed).isTrue();
        source.verify(postRequestedFor(urlPathMatching("/jobs/tasks/" + task.taskId() + "/complete"))
                .withQueryParam("workerId", equalTo(workerId.toString())));
    }

    @Test
    void reportTaskCompleted_whenSourceRejects_returnsFalse() {
        WorkerTaskAssignment task = workerTaskAssignment();
        source.stubFor(post(urlPathMatching("/jobs/tasks/" + task.taskId() + "/complete"))
                .willReturn(aResponse().withStatus(404)));

        assertThat(claimTaskService.reportTaskCompleted(source.baseUrl(), task, queryResult())).isFalse();
    }

    private static TaskAssignmentResponse taskAssignment() {
        return new TaskAssignmentResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "SELECT * FROM input_table",
                schema());
    }

    private static WorkerTaskAssignment workerTaskAssignment() {
        TaskAssignmentResponse task = taskAssignment();
        return new WorkerTaskAssignment(
                task.taskId(),
                task.jobId(),
                task.perChunkSql(),
                task.schema(),
                java.nio.file.Path.of("data.csv"));
    }

    private static QueryResult queryResult() {
        return new QueryResult(
                List.of("total_sales"),
                List.of("BIGINT"),
                List.of(List.of(30)));
    }

    private static String taskJson(TaskAssignmentResponse task) {
        return """
                {
                  "taskId": "%s",
                  "jobId": "%s",
                  "perChunkSql": "%s",
                  "schema": {
                    "columns": [
                      {"name": "id", "type": "BIGINT"}
                    ]
                  }
                }
                """.formatted(
                task.taskId(),
                task.jobId(),
                task.perChunkSql());
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")));
    }
}


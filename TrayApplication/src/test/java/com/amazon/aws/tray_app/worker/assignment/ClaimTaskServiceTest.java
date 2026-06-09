package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.transfer.ClaimedTaskChunkHeaders;
import com.github.luben.zstd.ZstdOutputStream;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import net.jpountz.lz4.LZ4FrameOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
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
        claimTaskService = new ClaimTaskService(
                nodeIdentityService,
                new ClaimedChunkInputDecoder(),
                2000,
                30000);
    }

    @AfterEach
    void tearDown() {
        source.stop();
    }

    @Test
    void claimAndDownloadChunk_whenSourceReturnsTask_returnsTaskAssignment() throws Exception {
        TaskAssignmentResponse task = taskAssignment();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withHeaders(taskHeaders(task))
                        .withBody("id\n1\n")));

        Optional<WorkerTaskAssignment> assignment = claimTaskService.claimAndDownloadChunk(source.baseUrl());

        assertThat(assignment).isPresent();
        assertThat(assignment.get().taskId()).isEqualTo(task.taskId());
        assertThat(Files.readString(assignment.get().chunkFile())).isEqualTo("id\n1\n");
        Files.deleteIfExists(assignment.get().chunkFile());
        source.verify(getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader("Accept-Encoding", equalTo("zstd, lz4, gzip")));
    }

    @Test
    void claimAndDownloadChunk_whenSourceReturnsZstd_decompressesChunkFile() throws Exception {
        TaskAssignmentResponse task = taskAssignment();
        byte[] zstdChunk = zstd("id\n1\n");
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withHeader("Content-Encoding", "zstd")
                        .withHeaders(taskHeaders(task))
                        .withBody(zstdChunk)));

        Optional<WorkerTaskAssignment> assignment = claimTaskService.claimAndDownloadChunk(source.baseUrl());

        assertThat(assignment).isPresent();
        assertThat(Files.readString(assignment.get().chunkFile())).isEqualTo("id\n1\n");
        Files.deleteIfExists(assignment.get().chunkFile());
    }

    @Test
    void claimAndDownloadChunk_whenZstdHeaderIsMissing_detectsFrameSignature() throws Exception {
        TaskAssignmentResponse task = taskAssignment();
        byte[] zstdChunk = zstd("id\n1\n");
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withHeaders(taskHeaders(task))
                        .withBody(zstdChunk)));

        Optional<WorkerTaskAssignment> assignment = claimTaskService.claimAndDownloadChunk(source.baseUrl());

        assertThat(assignment).isPresent();
        assertThat(Files.readString(assignment.get().chunkFile())).isEqualTo("id\n1\n");
        Files.deleteIfExists(assignment.get().chunkFile());
    }

    @Test
    void claimAndDownloadChunk_whenSourceReturnsLz4_decompressesChunkFile() throws Exception {
        TaskAssignmentResponse task = taskAssignment();
        byte[] lz4Chunk = lz4("id\n1\n");
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withHeader("Content-Encoding", "lz4")
                        .withHeaders(taskHeaders(task))
                        .withBody(lz4Chunk)));

        Optional<WorkerTaskAssignment> assignment = claimTaskService.claimAndDownloadChunk(source.baseUrl());

        assertThat(assignment).isPresent();
        assertThat(Files.readString(assignment.get().chunkFile())).isEqualTo("id\n1\n");
        Files.deleteIfExists(assignment.get().chunkFile());
    }

    @Test
    void claimAndDownloadChunk_whenSourceReturnsGzip_decompressesChunkFile() throws Exception {
        TaskAssignmentResponse task = taskAssignment();
        byte[] gzippedChunk = gzip("id\n1\n");
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withHeader("Content-Encoding", "gzip")
                        .withHeaders(taskHeaders(task))
                        .withBody(gzippedChunk)));

        Optional<WorkerTaskAssignment> assignment = claimTaskService.claimAndDownloadChunk(source.baseUrl());

        assertThat(assignment).isPresent();
        assertThat(Files.readString(assignment.get().chunkFile())).isEqualTo("id\n1\n");
        Files.deleteIfExists(assignment.get().chunkFile());
    }

    @Test
    void claimAndDownloadChunk_whenSourceHasNoTask_returnsEmpty() {
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse().withStatus(204)));

        assertThat(claimTaskService.claimAndDownloadChunk(source.baseUrl())).isEmpty();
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

    @Test
    void releaseTask_sendsWorkerIdToSource() {
        WorkerTaskAssignment task = workerTaskAssignment();
        source.stubFor(post(urlPathMatching("/jobs/tasks/" + task.taskId() + "/release"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse().withStatus(200)));

        TaskReleaseOutcome outcome = claimTaskService.releaseTask(source.baseUrl(), task);

        assertThat(outcome).isEqualTo(TaskReleaseOutcome.RELEASED);
        source.verify(postRequestedFor(urlPathMatching("/jobs/tasks/" + task.taskId() + "/release"))
                .withQueryParam("workerId", equalTo(workerId.toString())));
    }

    @Test
    void releaseTask_whenSourceRejects_returnsFalse() {
        WorkerTaskAssignment task = workerTaskAssignment();
        source.stubFor(post(urlPathMatching("/jobs/tasks/" + task.taskId() + "/release"))
                .willReturn(aResponse().withStatus(404)));

        TaskReleaseOutcome outcome = claimTaskService.releaseTask(source.baseUrl(), task);

        assertThat(outcome).isEqualTo(TaskReleaseOutcome.REJECTED);
        source.verify(1, postRequestedFor(urlPathMatching("/jobs/tasks/" + task.taskId() + "/release")));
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

    private static com.github.tomakehurst.wiremock.http.HttpHeaders taskHeaders(TaskAssignmentResponse task) {
        HttpHeaders sourceHeaders = ClaimedTaskChunkHeaders.from(task);
        List<com.github.tomakehurst.wiremock.http.HttpHeader> wireMockHeaders = sourceHeaders.headerSet().stream()
                .map(entry -> new com.github.tomakehurst.wiremock.http.HttpHeader(entry.getKey(), entry.getValue()))
                .toList();
        return new com.github.tomakehurst.wiremock.http.HttpHeaders(wireMockHeaders);
    }

    private static byte[] gzip(String value) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(value.getBytes());
        }
        return output.toByteArray();
    }

    private static byte[] lz4(String value) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (LZ4FrameOutputStream lz4 = new LZ4FrameOutputStream(output)) {
            lz4.write(value.getBytes());
        }
        return output.toByteArray();
    }

    private static byte[] zstd(String value) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZstdOutputStream zstd = new ZstdOutputStream(output, 1)) {
            zstd.write(value.getBytes());
        }
        return output.toByteArray();
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")));
    }
}


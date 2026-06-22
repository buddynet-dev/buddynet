package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.chunking.staging.StagingBundleId;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkHeaders;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.tray_app.source.task.transfer.ClaimedTaskChunkHeaders;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import com.amazon.aws.tray_app.worker.result.ResultMediaTypes;
import com.amazon.aws.tray_app.worker.staging.StagingChunkDownloader;
import com.amazon.aws.tray_app.worker.staging.WorkerStagingProperties;
import com.amazon.aws.tray_app.worker.staging.cache.StagedChunkCache;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;
import com.amazon.aws.tray_app.worker.transfer.ChunkInputDecoder;
import com.github.luben.zstd.ZstdOutputStream;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.binaryEqualTo;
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

    private static final BooleanSupplier NEVER_CANCELLED = () -> false;

    @TempDir
    Path tempDir;

    private final UUID workerId = UUID.randomUUID();
    private final UUID sourceNodeId = UUID.randomUUID();
    private WireMockServer source;
    private StagedChunkCache cache;
    private ClaimTaskService claimTaskService;
    private WorkerStagingProperties properties;
    private NodeIdentityService identity;

    @BeforeEach
    void setUp() {
        source = new WireMockServer(
                WireMockConfiguration.wireMockConfig().dynamicPort());
        source.start();

        properties = new WorkerStagingProperties();
        properties.setCacheDirectory(tempDir.toString());
        properties.setMaxCacheSize(DataSize.ofMegabytes(1));
        properties.setReadTimeoutMs(30000);
        cache = new StagedChunkCache(properties);
        identity = mock(NodeIdentityService.class);
        when(identity.getNodeId()).thenReturn(workerId);
        claimTaskService = newClaimTaskService(new ChunkInputDecoder());
    }

    @AfterEach
    void tearDown() {
        cache.destroy();
        source.stop();
    }

    @Test
    void pollWork_executionResponse_assignsAndDownloadsInOneRequest()
            throws Exception {
        TaskAssignmentResponse task = taskAssignment(null);
        byte[] encoded = zstd("id\n1\n".getBytes());
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withHeader("Content-Encoding", "zstd")
                        .withHeaders(executionHeaders(task, true))
                        .withBody(encoded)));

        RemoteWorkResult result = claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED);

        assertThat(result).isInstanceOf(RemoteWorkResult.Execution.class);
        WorkerTaskAssignment assignment =
                ((RemoteWorkResult.Execution) result).task();
        assertThat(assignment.taskId()).isEqualTo(task.taskId());
        assertThat(assignment.executionPlan().resultTransportFormat())
                .isEqualTo(ResultTransportFormat.QUERY_RESULT_JSON);
        assertThat(assignment.temporaryChunkFile()).isTrue();
        assertThat(Files.readString(assignment.chunkFile())).isEqualTo("id\n1\n");
        Files.deleteIfExists(assignment.chunkFile());
        source.verify(getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader("Accept-Encoding", equalTo("zstd, lz4, gzip")));
        source.verify(getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader(
                        WorkerWorkHeaders.MAX_STAGING_CHUNK_BYTES,
                        equalTo(Long.toString(DataSize.ofMegabytes(1).toBytes()))));
    }

    @Test
    void pollWork_stagingResponse_cachesAndAcknowledgesOnNextRequest()
            throws Exception {
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 2);
        byte[] decoded = "id\n1\n".getBytes();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Encoding", "zstd")
                        .withHeaders(stagingHeaders(chunkId, decoded.length))
                        .withBody(zstd(decoded))));

        RemoteWorkResult first = claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED);

        assertThat(first).isInstanceOf(RemoteWorkResult.Staged.class);
        assertThat(cache.find(new StagedChunkKey(sourceNodeId, chunkId))).isPresent();

        source.resetMappings();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse().withStatus(204)));
        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED))
                .isInstanceOf(RemoteWorkResult.NoWork.class);
        source.verify(getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader(
                        WorkerWorkHeaders.CACHED_CHUNK,
                        equalTo(WorkerWorkHeaders.encodeChunkId(chunkId))));
    }

    @Test
    void pollWork_cachedExecution_reusesStagedFileWithoutResponseBody()
            throws Exception {
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        StagedChunkKey key = new StagedChunkKey(sourceNodeId, chunkId);
        byte[] cachedContent = "id\ncached\n".getBytes();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Encoding", "zstd")
                        .withHeaders(stagingHeaders(chunkId, cachedContent.length))
                        .withBody(zstd(cachedContent))));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);
        Path bundleFile = cache.find(key).orElseThrow().chunkFile();

        source.resetMappings();
        TaskAssignmentResponse task = taskAssignment(chunkId);
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(executionHeaders(task, false))));

        RemoteWorkResult result = claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED);

        WorkerTaskAssignment assignment =
                ((RemoteWorkResult.Execution) result).task();
        assertThat(assignment.chunkFile()).isNotEqualTo(bundleFile);
        assertThat(Files.readAllBytes(assignment.chunkFile()))
                .isEqualTo(cachedContent);
        assertThat(assignment.temporaryChunkFile()).isTrue();
        Files.deleteIfExists(assignment.chunkFile());
    }

    @Test
    void pollWork_cachedExecutionMiss_reportsEvictionOnNextRequest()
            throws Exception {
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        byte[] cachedContent = "id\ncached\n".getBytes();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(stagingHeaders(chunkId, cachedContent.length))
                        .withBody(cachedContent)));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);
        claimTaskService.invalidateSource(source.baseUrl());

        source.resetMappings();
        TaskAssignmentResponse task = taskAssignment(chunkId);
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(executionHeaders(task, false))));
        source.stubFor(post(urlPathMatching(
                        "/jobs/tasks/" + task.taskId() + "/release"))
                .willReturn(aResponse().withStatus(200)));

        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED))
                .isInstanceOf(RemoteWorkResult.RetryAfter.class);

        source.resetMappings();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse().withStatus(204)));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);

        source.verify(getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader(
                        WorkerWorkHeaders.EVICTED_CHUNK,
                        equalTo(WorkerWorkHeaders.encodeChunkId(chunkId))));
    }

    @Test
    void pollWork_bundleEviction_reportsGenerationOnce() {
        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagingChunkId firstChunkId =
                new StagingChunkId(fileId, generationId, 0);
        StagingChunkId secondChunkId =
                new StagingChunkId(fileId, generationId, 1);
        byte[] firstContent = "id\nfirst\n".getBytes();
        byte[] secondContent = "id\nsecond\n".getBytes();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .inScenario("stage bundle")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(stagingHeaders(
                                firstChunkId,
                                firstContent.length))
                        .withBody(firstContent))
                .willSetStateTo("first staged"));
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .inScenario("stage bundle")
                .whenScenarioStateIs("first staged")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(stagingHeaders(
                                secondChunkId,
                                secondContent.length))
                        .withBody(secondContent)));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);
        cache.invalidateGeneration(sourceNodeId, fileId, generationId);
        source.resetMappings();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse().withStatus(204)));

        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);

        StagingBundleId bundleId = new StagingBundleId(fileId, generationId);
        source.verify(1, getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader(
                        WorkerWorkHeaders.EVICTED_BUNDLE,
                        equalTo(WorkerWorkHeaders.encodeBundleId(bundleId))));
    }

    @Test
    void pollWork_retryResponse_returnsRequestedDelay() {
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("X-Tray-Retry-After-Millis", "400")));

        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED))
                .isEqualTo(new RemoteWorkResult.RetryAfter(400));
    }

    @Test
    void pollWork_terminalNoContentResponse_marksSourceUnavailable() {
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(204)
                        .withHeader(
                                WorkerWorkHeaders.SOURCE_AVAILABLE,
                                "false")));

        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED))
                .isInstanceOf(RemoteWorkResult.SourceUnavailable.class);
    }

    @Test
    void pollWork_whenExecutionDownloadFails_releasesClaimedTask() {
        claimTaskService = newClaimTaskService(new ChunkInputDecoder() {
            @Override
            public InputStream decode(ClientHttpResponse response,
                                      InputStream encodedInput) throws IOException {
                throw new IOException("broken encoded stream");
            }
        });
        TaskAssignmentResponse task = taskAssignment(null);
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(executionHeaders(task, true))
                        .withBody("encoded-content")));
        source.stubFor(post(urlPathMatching(
                        "/jobs/tasks/" + task.taskId() + "/release"))
                .willReturn(aResponse().withStatus(200)));

        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED))
                .isInstanceOf(RemoteWorkResult.RetryAfter.class);

        source.verify(postRequestedFor(urlPathMatching(
                "/jobs/tasks/" + task.taskId() + "/release")));
    }

    @Test
    void pollWork_whenExecutionDownloadIsCancelled_releasesClaimedTask() {
        TaskAssignmentResponse task = taskAssignment(null);
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(executionHeaders(task, true))
                        .withBody("chunk-content")));
        source.stubFor(post(urlPathMatching(
                        "/jobs/tasks/" + task.taskId() + "/release"))
                .willReturn(aResponse().withStatus(200)));

        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                () -> true))
                .isInstanceOf(RemoteWorkResult.RetryAfter.class);

        source.verify(postRequestedFor(urlPathMatching(
                "/jobs/tasks/" + task.taskId() + "/release")));
    }

    @Test
    void pollWork_whenStagingDownloadFails_releasesReservationOnNextPoll() {
        claimTaskService = newClaimTaskService(new ChunkInputDecoder() {
            @Override
            public InputStream decode(ClientHttpResponse response,
                                      InputStream encodedInput) throws IOException {
                throw new IOException("broken staging stream");
            }
        });
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(stagingHeaders(chunkId, 10))
                        .withBody("encoded-content")));

        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED))
                .isInstanceOf(RemoteWorkResult.RetryAfter.class);

        source.resetMappings();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse().withStatus(204)));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);

        source.verify(getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader(
                        WorkerWorkHeaders.EVICTED_CHUNK,
                        equalTo(WorkerWorkHeaders.encodeChunkId(chunkId))));
    }

    @Test
    void pollWork_whenSourceRestartsAtSameUrl_discardsOldSourceCache()
            throws Exception {
        StagingChunkId oldChunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        byte[] oldContent = "id\nold\n".getBytes();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(stagingHeaders(oldChunkId, oldContent.length))
                        .withBody(oldContent)));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);
        StagedChunkKey oldKey = new StagedChunkKey(sourceNodeId, oldChunkId);
        assertThat(cache.find(oldKey)).isPresent();

        UUID restartedSourceNodeId = UUID.randomUUID();
        StagingChunkId newChunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        byte[] newContent = "id\nnew\n".getBytes();
        HttpHeaders headers = StagingChunkHeaders.from(
                newChunkId,
                newContent.length);
        WorkerWorkHeaders.addResponseHeaders(
                headers,
                WorkerWorkType.STAGING,
                restartedSourceNodeId,
                true);
        source.resetMappings();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(wireMockHeaders(headers))
                        .withBody(newContent)));

        assertThat(claimTaskService.pollWork(
                source.baseUrl(),
                NEVER_CANCELLED))
                .isInstanceOf(RemoteWorkResult.Staged.class);

        assertThat(cache.find(oldKey)).isEmpty();
        assertThat(cache.find(new StagedChunkKey(
                restartedSourceNodeId,
                newChunkId))).isPresent();
    }

    @Test
    void invalidateSource_discardsCachedChunksForRememberedSource()
            throws Exception {
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        byte[] content = "id\ncached\n".getBytes();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(stagingHeaders(chunkId, content.length))
                        .withBody(content)));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);
        StagedChunkKey key = new StagedChunkKey(sourceNodeId, chunkId);
        Path cachedFile = cache.find(key).orElseThrow().chunkFile();

        claimTaskService.invalidateSource(source.baseUrl());

        assertThat(cache.find(key)).isEmpty();
        assertThat(cachedFile).doesNotExist();
    }

    @Test
    void invalidateSource_resetsSourceAssignmentsOnNextSuccessfulPoll()
            throws Exception {
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        byte[] content = "id\ncached\n".getBytes();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeaders(stagingHeaders(chunkId, content.length))
                        .withBody(content)));
        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);
        claimTaskService.invalidateSource(source.baseUrl());
        source.resetRequests();
        source.stubFor(get(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .willReturn(aResponse().withStatus(204)));

        claimTaskService.pollWork(source.baseUrl(), NEVER_CANCELLED);

        source.verify(getRequestedFor(urlPathEqualTo("/jobs/tasks/claim-chunk"))
                .withHeader(
                        WorkerWorkHeaders.RESET_STAGED_CHUNKS,
                        equalTo("true")));
    }

    private ClaimTaskService newClaimTaskService(ChunkInputDecoder decoder) {
        return new ClaimTaskService(
                identity,
                decoder,
                new StagingChunkDownloader(cache, decoder),
                cache,
                properties);
    }

    @Test
    void reportAndRelease_sendWorkerIdentity() {
        WorkerTaskAssignment task = workerTaskAssignment();
        source.stubFor(post(urlPathMatching(
                        "/jobs/tasks/" + task.taskId() + "/complete"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse().withStatus(200)));
        source.stubFor(post(urlPathMatching(
                        "/jobs/tasks/" + task.taskId() + "/release"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .willReturn(aResponse().withStatus(200)));

        assertThat(claimTaskService.reportTaskCompleted(
                source.baseUrl(), task, queryResult())).isTrue();
        assertThat(claimTaskService.releaseTask(source.baseUrl(), task))
                .isEqualTo(TaskReleaseOutcome.RELEASED);
    }

    private TaskAssignmentResponse taskAssignment(StagingChunkId chunkId) {
        return new TaskAssignmentResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                executionPlan(),
                chunkId);
    }

    @Test
    void reportTaskArtifact_streamsArrowFile() throws Exception {
        WorkerTaskAssignment task = workerTaskAssignment();
        byte[] content = "arrow-ipc-content".getBytes();
        Path artifactPath = Files.write(
                tempDir.resolve("task-result.arrow"),
                content);
        QueryResultArtifact artifact =
                new QueryResultArtifact(artifactPath, content.length);
        source.stubFor(post(urlPathMatching(
                        "/jobs/tasks/" + task.taskId() + "/complete"))
                .withQueryParam("workerId", equalTo(workerId.toString()))
                .withHeader(
                        "Content-Type",
                        equalTo(ResultMediaTypes.ARROW_IPC_STREAM_VALUE))
                .withRequestBody(binaryEqualTo(content))
                .willReturn(aResponse().withStatus(200)));

        assertThat(claimTaskService.reportTaskArtifact(
                source.baseUrl(),
                task,
                artifact)).isTrue();

        assertThat(artifactPath).exists();
        artifact.close();
    }

    private WorkerTaskAssignment workerTaskAssignment() {
        TaskAssignmentResponse task = taskAssignment(null);
        return new WorkerTaskAssignment(
                task.taskId(),
                task.jobId(),
                task.executionPlan(),
                Path.of("data.csv"),
                null,
                true);
    }

    private TaskExecutionPlan executionPlan() {
        return new TaskExecutionPlan(
                "SELECT * FROM input_table",
                schema(),
                ResultTransportFormat.QUERY_RESULT_JSON);
    }

    private com.github.tomakehurst.wiremock.http.HttpHeaders executionHeaders(
            TaskAssignmentResponse task,
            boolean chunkIncluded) {
        HttpHeaders headers = ClaimedTaskChunkHeaders.from(task);
        WorkerWorkHeaders.addResponseHeaders(
                headers,
                WorkerWorkType.EXECUTION,
                sourceNodeId,
                chunkIncluded);
        return wireMockHeaders(headers);
    }

    private com.github.tomakehurst.wiremock.http.HttpHeaders stagingHeaders(
            StagingChunkId chunkId,
            long sizeBytes) {
        HttpHeaders headers = StagingChunkHeaders.from(chunkId, sizeBytes);
        WorkerWorkHeaders.addResponseHeaders(
                headers,
                WorkerWorkType.STAGING,
                sourceNodeId,
                true);
        return wireMockHeaders(headers);
    }

    private com.github.tomakehurst.wiremock.http.HttpHeaders wireMockHeaders(
            HttpHeaders headers) {
        return new com.github.tomakehurst.wiremock.http.HttpHeaders(
                headers.headerSet().stream()
                        .map(entry ->
                                new com.github.tomakehurst.wiremock.http.HttpHeader(
                                        entry.getKey(),
                                        entry.getValue()))
                        .toList());
    }

    private byte[] zstd(byte[] value) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZstdOutputStream zstd = new ZstdOutputStream(output, 1)) {
            zstd.write(value);
        }
        return output.toByteArray();
    }

    private QueryResult queryResult() {
        return new QueryResult(
                List.of("total_sales"),
                List.of("BIGINT"),
                List.of(List.of(30)));
    }

    private CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")));
    }
}

package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.config.BenchmarkProperties;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunk;
import com.amazon.aws.tray_app.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingBundleId;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkResponseFactory;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.result.ResultSpoolService;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import com.amazon.aws.tray_app.worker.result.ResultMediaTypes;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.tray_app.source.task.transfer.ClaimedTaskChunkHeaders;
import com.amazon.aws.tray_app.source.transfer.ChunkTransferWriter;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import com.amazon.aws.tray_app.worker.assignment.WorkerWorkHeaders;
import com.github.luben.zstd.ZstdInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.ResponseEntity;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskControllerTest {

    private final TaskAssignmentService taskAssignmentService = mock(TaskAssignmentService.class);
    private final CsvChunkStreamWriter csvChunkStreamWriter = mock(CsvChunkStreamWriter.class);
    private final StagingAssignmentService stagingAssignmentService =
            mock(StagingAssignmentService.class);
    private final StagingChunkResponseFactory stagingResponseFactory =
            mock(StagingChunkResponseFactory.class);
    private final JobService jobService = mock(JobService.class);
    private final NodeIdentityService nodeIdentityService = nodeIdentityService();
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new TaskController(
                    taskAssignmentService,
                    new ClaimedTaskChunkResponseFactory(
                            csvChunkStreamWriter,
                            new ChunkTransferWriter(),
                            nodeIdentityService,
                            new BenchmarkProperties()),
                    stagingAssignmentService,
                    stagingResponseFactory,
                    jobService,
                    new ResultSpoolService("")))
            .build();

    @Test
    void claimAndDownloadChunk_whenTaskAvailable_streamsChunkWithAssignmentMetadata() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, jobId, executionPlan(), null);
        AssignedTaskChunk chunk = new AssignedTaskChunk(
                Path.of("data.csv"),
                new ChunkBoundary(0, 8),
                new ChunkBoundary(8, 16),
                null);

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.of(response));
        when(taskAssignmentService.assignedTaskChunk(taskId, workerId)).thenReturn(Optional.of(chunk));

        var result = mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString()))
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(header().string(ClaimedTaskChunkHeaders.TASK_ID, taskId.toString()))
                .andExpect(header().string(ClaimedTaskChunkHeaders.JOB_ID, jobId.toString()))
                .andExpect(header().exists(ClaimedTaskChunkHeaders.PER_CHUNK_SQL))
                .andExpect(header().exists(ClaimedTaskChunkHeaders.SCHEMA))
                .andExpect(header().string(
                        ClaimedTaskChunkHeaders.RESULT_FORMAT,
                        ResultTransportFormat.QUERY_RESULT_JSON.name()))
                .andExpect(header().longValue("Content-Length", 16));

        verify(csvChunkStreamWriter).write(
                eq(chunk.sourceFile()),
                eq(chunk.headerBoundary()),
                eq(chunk.chunkBoundary()),
                any());
    }

    @Test
    void claimAndDownloadChunk_whenPreparedFileExists_streamsPreparedFile() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Path preparedFile = Path.of("prepared.csv");
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, jobId, executionPlan(), null);
        AssignedTaskChunk chunk = new AssignedTaskChunk(
                Path.of("data.csv"),
                new ChunkBoundary(0, 8),
                new ChunkBoundary(8, 16),
                preparedFile);

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.of(response));
        when(taskAssignmentService.assignedTaskChunk(taskId, workerId)).thenReturn(Optional.of(chunk));

        var result = mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString()))
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(header().longValue("Content-Length", 16));

        verify(csvChunkStreamWriter).writePrepared(eq(preparedFile), any());
    }

    @Test
    void claimAndDownloadChunk_whenWorkerResetsCache_clearsItsStagingAssignments()
            throws Exception {
        UUID workerId = UUID.randomUUID();
        when(taskAssignmentService.assignNextRemoteTask(workerId))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString())
                        .header(WorkerWorkHeaders.RESET_STAGED_CHUNKS, "true"))
                .andExpect(status().isNoContent());

        verify(stagingAssignmentService).evictAll(workerId);
    }

    @Test
    void claimAndDownloadChunk_whenWorkerEvictsBundle_clearsGenerationAssignments()
            throws Exception {
        UUID workerId = UUID.randomUUID();
        StagingBundleId bundleId =
                new StagingBundleId(UUID.randomUUID(), UUID.randomUUID());
        StagingBundleId secondBundleId =
                new StagingBundleId(UUID.randomUUID(), UUID.randomUUID());
        when(taskAssignmentService.assignNextRemoteTask(workerId))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString())
                        .header(
                                WorkerWorkHeaders.EVICTED_BUNDLE,
                                WorkerWorkHeaders.encodeBundleId(bundleId),
                                WorkerWorkHeaders.encodeBundleId(secondBundleId)))
                .andExpect(status().isNoContent());

        verify(stagingAssignmentService).evictBundle(workerId, bundleId);
        verify(stagingAssignmentService).evictBundle(workerId, secondBundleId);
    }

    @Test
    void claimAndDownloadChunk_whenWorkerAcceptsLz4_returnsLz4Stream() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, jobId, executionPlan(), null);
        AssignedTaskChunk chunk = new AssignedTaskChunk(
                Path.of("data.csv"),
                new ChunkBoundary(0, 8),
                new ChunkBoundary(8, 16),
                null);

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.of(response));
        when(taskAssignmentService.assignedTaskChunk(taskId, workerId)).thenReturn(Optional.of(chunk));

        var result = mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString())
                        .header("Accept-Encoding", "lz4, gzip"))
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "lz4"))
                .andExpect(header().string("Vary", "Accept-Encoding"))
                .andExpect(header().doesNotExist("Content-Length"));

        verify(csvChunkStreamWriter).write(
                eq(chunk.sourceFile()),
                eq(chunk.headerBoundary()),
                eq(chunk.chunkBoundary()),
                any());
    }

    @Test
    void claimAndDownloadChunk_whenWorkerAcceptsZstd_returnsCompleteZstdStream() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        byte[] content = "id\n1\n".getBytes(StandardCharsets.UTF_8);
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, jobId, executionPlan(), null);
        AssignedTaskChunk chunk = new AssignedTaskChunk(
                Path.of("data.csv"),
                new ChunkBoundary(0, 3),
                new ChunkBoundary(3, content.length),
                null);

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.of(response));
        when(taskAssignmentService.assignedTaskChunk(taskId, workerId)).thenReturn(Optional.of(chunk));
        doAnswer(invocation -> {
            ((java.io.OutputStream) invocation.getArgument(3)).write(content);
            return null;
        }).when(csvChunkStreamWriter).write(
                eq(chunk.sourceFile()),
                eq(chunk.headerBoundary()),
                eq(chunk.chunkBoundary()),
                any());

        var result = mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString())
                        .header("Accept-Encoding", "zstd, lz4, gzip"))
                .andReturn();

        byte[] encoded = mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "zstd"))
                .andExpect(header().string("Vary", "Accept-Encoding"))
                .andExpect(header().doesNotExist("Content-Length"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        try (ZstdInputStream zstd = new ZstdInputStream(new ByteArrayInputStream(encoded))) {
            assertThat(zstd.readAllBytes()).isEqualTo(content);
        }
    }

    @Test
    void claimAndDownloadChunk_whenWorkerAcceptsOnlyGzip_returnsGzipStream() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, jobId, executionPlan(), null);
        AssignedTaskChunk chunk = new AssignedTaskChunk(
                Path.of("data.csv"),
                new ChunkBoundary(0, 8),
                new ChunkBoundary(8, 16),
                null);

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.of(response));
        when(taskAssignmentService.assignedTaskChunk(taskId, workerId)).thenReturn(Optional.of(chunk));

        var result = mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString())
                        .header("Accept-Encoding", "gzip"))
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "gzip"))
                .andExpect(header().string("Vary", "Accept-Encoding"))
                .andExpect(header().doesNotExist("Content-Length"));
    }

    @Test
    void claimAndDownloadChunk_whenNoTaskAvailable_returns204() throws Exception {
        UUID workerId = UUID.randomUUID();

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString()))
                .andExpect(status().isNoContent())
                .andExpect(header().string(
                        WorkerWorkHeaders.SOURCE_AVAILABLE,
                        "false"));
        verify(stagingAssignmentService).recordWorkerPoll(workerId, true);
    }

    @Test
    void claimAndDownloadChunk_whenWorkerDoesNotAcceptStaging_recordsThatCapacity()
            throws Exception {
        UUID workerId = UUID.randomUUID();

        when(taskAssignmentService.assignNextRemoteTask(workerId))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString())
                        .header(WorkerWorkHeaders.ACCEPT_STAGING, "false"))
                .andExpect(status().isNoContent());

        verify(stagingAssignmentService).recordWorkerPoll(workerId, false);
        verify(stagingAssignmentService, never())
                .reserveNext(workerId, Long.MAX_VALUE);
    }

    @Test
    void claimAndDownloadChunk_whenPreparedWorkRemains_requestsAnotherPoll()
            throws Exception {
        UUID workerId = UUID.randomUUID();
        when(taskAssignmentService.assignNextRemoteTask(workerId))
                .thenReturn(Optional.empty());
        when(stagingAssignmentService.hasWorkerVisibleWork()).thenReturn(true);

        mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString()))
                .andExpect(status().isAccepted())
                .andExpect(header().string(
                        WorkerWorkHeaders.RETRY_AFTER_MILLIS,
                        "250"));
    }

    @Test
    void claimAndDownloadChunk_whenJobIsRunningButNoTaskIsReady_returns202()
            throws Exception {
        UUID workerId = UUID.randomUUID();
        when(jobService.hasRunningJob()).thenReturn(true);
        when(taskAssignmentService.assignNextRemoteTask(workerId))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString()))
                .andExpect(status().isAccepted())
                .andExpect(header().string(
                        WorkerWorkHeaders.RETRY_AFTER_MILLIS,
                        "250"));
    }

    @Test
    void claimAndDownloadChunk_whenPreparedChunkIsAvailable_returnsStagingWork()
            throws Exception {
        UUID workerId = UUID.randomUUID();
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        PreparedCsvChunk chunk = new PreparedCsvChunk(
                chunkId,
                new ChunkBoundary(1, 10),
                Path.of("prepared.csv"),
                9);
        when(stagingAssignmentService.reserveNext(workerId, 1024))
                .thenReturn(Optional.of(chunk));
        when(stagingResponseFactory.ok(eq(chunk), eq(workerId), eq(null), any()))
                .thenReturn(ResponseEntity.ok().body(output -> { }));

        var result = mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString())
                        .header(WorkerWorkHeaders.ACCEPT_STAGING, "true")
                        .header(
                                WorkerWorkHeaders.MAX_STAGING_CHUNK_BYTES,
                                "1024"))
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk());
        verify(stagingAssignmentService).reserveNext(workerId, 1024);
    }

    @Test
    void claimAndDownloadChunk_whenAssignedChunkIsCached_returnsMetadataOnly()
            throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        StagingChunkId chunkId =
                new StagingChunkId(UUID.randomUUID(), UUID.randomUUID(), 0);
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId,
                UUID.randomUUID(),
                executionPlan(),
                chunkId);
        AssignedTaskChunk chunk = new AssignedTaskChunk(
                Path.of("data.csv"),
                new ChunkBoundary(0, 8),
                new ChunkBoundary(8, 16),
                Path.of("prepared.csv"));
        when(taskAssignmentService.assignNextRemoteTask(workerId))
                .thenReturn(Optional.of(response));
        when(stagingAssignmentService.isCachedBy(workerId, chunkId))
                .thenReturn(true);
        when(taskAssignmentService.assignedTaskChunk(taskId, workerId))
                .thenReturn(Optional.of(chunk));

        var result = mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString()))
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        WorkerWorkHeaders.CHUNK_INCLUDED,
                        "false"))
                .andExpect(header().doesNotExist("Content-Length"));
        verifyNoInteractions(csvChunkStreamWriter);
    }

    @Test
    void claimAndDownloadChunk_whenAssignedChunkCannotBeResolved_releasesTask() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, UUID.randomUUID(), executionPlan(), null);
        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.of(response));
        when(taskAssignmentService.assignedTaskChunk(taskId, workerId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/jobs/tasks/claim-chunk")
                        .param("workerId", workerId.toString()))
                .andExpect(status().isNotFound());

        verify(taskAssignmentService).releaseTask(taskId, workerId);
    }

    @Test
    void responseFactory_whenStreamingFails_releasesTask() {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, UUID.randomUUID(), executionPlan(), null);
        AssignedTaskChunk chunk = new AssignedTaskChunk(
                Path.of("data.csv"),
                new ChunkBoundary(0, 8),
                new ChunkBoundary(8, 16),
                null);
        Runnable releaseAssignment = mock(Runnable.class);
        doAnswer(invocation -> {
            throw new UncheckedIOException(new java.io.IOException("stream failed"));
        }).when(csvChunkStreamWriter).write(
                eq(chunk.sourceFile()),
                eq(chunk.headerBoundary()),
                eq(chunk.chunkBoundary()),
                any());

        var body = new ClaimedTaskChunkResponseFactory(
                csvChunkStreamWriter,
                new ChunkTransferWriter(),
                nodeIdentityService,
                new BenchmarkProperties())
                .ok(response, workerId, chunk, "zstd", true, releaseAssignment)
                .getBody();

        assertThat(body).isNotNull();
        assertThatThrownBy(() -> body.writeTo(new ByteArrayOutputStream()))
                .isInstanceOf(UncheckedIOException.class);
        verify(releaseAssignment).run();
    }

    @Test
    void completeTask_whenTaskExists_returns200() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();

        when(taskAssignmentService.recordTaskResult(eq(taskId), eq(workerId), any())).thenReturn(true);

        mockMvc.perform(post("/jobs/tasks/{taskId}/complete", taskId)
                        .param("workerId", workerId.toString())
                        .contentType("application/json")
                        .content(completionJson()))
                .andExpect(status().isOk());
    }

    @Test
    void completeTask_whenTaskMissing_returns404() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();

        when(taskAssignmentService.recordTaskResult(eq(taskId), eq(workerId), any())).thenReturn(false);

        mockMvc.perform(post("/jobs/tasks/{taskId}/complete", taskId)
                        .param("workerId", workerId.toString())
                        .contentType("application/json")
                .content(completionJson()))
                .andExpect(status().isNotFound());
    }

    @Test
    void releaseTask_whenTaskExists_returns200() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        when(taskAssignmentService.releaseTask(taskId, workerId)).thenReturn(true);

        mockMvc.perform(post("/jobs/tasks/{taskId}/release", taskId)
                        .param("workerId", workerId.toString()))
                .andExpect(status().isOk());
    }

    @Test
    void releaseTask_whenTaskMissing_returns404() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        when(taskAssignmentService.releaseTask(taskId, workerId)).thenReturn(false);

        mockMvc.perform(post("/jobs/tasks/{taskId}/release", taskId)
                        .param("workerId", workerId.toString()))
                .andExpect(status().isNotFound());
    }

    private static String completionJson() {
        return """
                {
                  "columns": ["total_sales"],
                  "columnTypes": ["BIGINT"],
                  "rows": [[30]]
                }
                """;
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")));
    }

    @Test
    void completeArrowTask_spoolsRequestAndTransfersOwnership() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        byte[] content = "arrow-result".getBytes(StandardCharsets.UTF_8);
        ArgumentCaptor<QueryResultArtifact> artifactCaptor =
                ArgumentCaptor.forClass(QueryResultArtifact.class);
        when(taskAssignmentService.recordTaskArtifact(
                eq(taskId),
                eq(workerId),
                any())).thenReturn(true);

        mockMvc.perform(post("/jobs/tasks/{taskId}/complete", taskId)
                        .param("workerId", workerId.toString())
                        .contentType(ResultMediaTypes.ARROW_IPC_STREAM_VALUE)
                        .content(content))
                .andExpect(status().isOk());

        verify(taskAssignmentService).recordTaskArtifact(
                eq(taskId),
                eq(workerId),
                artifactCaptor.capture());
        QueryResultArtifact artifact = artifactCaptor.getValue();
        assertThat(artifact.sizeBytes()).isEqualTo(content.length);
        assertThat(Files.readAllBytes(artifact.path())).isEqualTo(content);
        artifact.close();
    }

    @Test
    void completeArrowTask_whenTaskMissing_deletesSpooledFile() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        ArgumentCaptor<QueryResultArtifact> artifactCaptor =
                ArgumentCaptor.forClass(QueryResultArtifact.class);
        when(taskAssignmentService.recordTaskArtifact(
                eq(taskId),
                eq(workerId),
                any())).thenReturn(false);

        mockMvc.perform(post("/jobs/tasks/{taskId}/complete", taskId)
                        .param("workerId", workerId.toString())
                        .contentType(ResultMediaTypes.ARROW_IPC_STREAM_VALUE)
                        .content("rejected-arrow-result"))
                .andExpect(status().isNotFound());

        verify(taskAssignmentService).recordTaskArtifact(
                eq(taskId),
                eq(workerId),
                artifactCaptor.capture());
        assertThat(artifactCaptor.getValue().path()).doesNotExist();
    }

    private static TaskExecutionPlan executionPlan() {
        return new TaskExecutionPlan(
                "SELECT * FROM input_table",
                schema(),
                ResultTransportFormat.QUERY_RESULT_JSON);
    }

    private static NodeIdentityService nodeIdentityService() {
        NodeIdentityService service = mock(NodeIdentityService.class);
        when(service.getNodeId()).thenReturn(UUID.randomUUID());
        return service;
    }
}



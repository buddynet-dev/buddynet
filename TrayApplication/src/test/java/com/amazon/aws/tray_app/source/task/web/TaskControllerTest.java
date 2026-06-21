package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.dto.AssignedTaskChunk;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.dto.TaskExecutionPlan;
import com.amazon.aws.tray_app.source.task.transfer.ClaimedTaskChunkHeaders;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import com.github.luben.zstd.ZstdInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskControllerTest {

    private final TaskAssignmentService taskAssignmentService = mock(TaskAssignmentService.class);
    private final CsvChunkStreamWriter csvChunkStreamWriter = mock(CsvChunkStreamWriter.class);
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new TaskController(
                    taskAssignmentService,
                    new ClaimedTaskChunkResponseFactory(csvChunkStreamWriter)))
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
                .andExpect(status().isNoContent());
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

    private static TaskExecutionPlan executionPlan() {
        return new TaskExecutionPlan(
                "SELECT * FROM input_table",
                schema(),
                ResultTransportFormat.QUERY_RESULT_JSON);
    }

    private static CsvSchema schema() {
        return new CsvSchema(List.of(new ColumnDefinition("id", "BIGINT")));
    }
}



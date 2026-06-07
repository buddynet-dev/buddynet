package com.amazon.aws.tray_app.source.task.web;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.io.CsvChunkStreamWriter;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskControllerTest {

    private final TaskAssignmentService taskAssignmentService = mock(TaskAssignmentService.class);
    private final CsvChunkStreamWriter csvChunkStreamWriter = mock(CsvChunkStreamWriter.class);
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new TaskController(taskAssignmentService, csvChunkStreamWriter))
            .build();

    @Test
    void pollTask_whenTaskAvailable_returnsAssignment() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                taskId, jobId, "SELECT * FROM input_table", schema());

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.of(response));

        mockMvc.perform(get("/jobs/tasks/poll")
                        .param("workerId", workerId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value(taskId.toString()))
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.perChunkSql").value("SELECT * FROM input_table"))
                .andExpect(jsonPath("$.schema.columns[0].name").value("id"))
                .andExpect(jsonPath("$.schema.columns[0].type").value("BIGINT"));
    }

    @Test
    void pollTask_whenNoTaskAvailable_returns204() throws Exception {
        UUID workerId = UUID.randomUUID();

        when(taskAssignmentService.assignNextRemoteTask(workerId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/jobs/tasks/poll")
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
}



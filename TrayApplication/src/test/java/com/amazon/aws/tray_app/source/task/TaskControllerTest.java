package com.amazon.aws.tray_app.source.task;

import com.amazon.aws.tray_app.source.chunking.Chunk;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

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
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new TaskController(taskAssignmentService))
            .build();

    @Test
    void pollTask_whenTaskAvailable_returnsAssignment() throws Exception {
        UUID workerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Task task = new Task(UUID.randomUUID(), new Chunk(10, 20), "SELECT * FROM data");
        TaskAssignmentResponse response = new TaskAssignmentResponse(
                task.taskId(), jobId, 10, 20, "SELECT * FROM data", "data.csv");

        when(taskAssignmentService.assignNextTask(workerId)).thenReturn(Optional.of(response));

        mockMvc.perform(get("/jobs/tasks/poll")
                        .param("workerId", workerId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value(task.taskId().toString()))
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.startByte").value(10))
                .andExpect(jsonPath("$.endByte").value(20))
                .andExpect(jsonPath("$.perChunkSql").value("SELECT * FROM data"))
                .andExpect(jsonPath("$.filePath").value("data.csv"));
    }

    @Test
    void pollTask_whenNoTaskAvailable_returns204() throws Exception {
        UUID workerId = UUID.randomUUID();

        when(taskAssignmentService.assignNextTask(workerId)).thenReturn(Optional.empty());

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
}

package com.amazon.aws.tray_app.job;

import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.task.model.Task;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.assignment.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.model.TaskStatus;
import com.amazon.aws.tray_app.tray.TrayManager;
import com.amazon.aws.tray_app.worker.WorkerService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.main.allow-bean-definition-overriding=true",
        "source.chunk-size=32MB"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class JobControllerTest {

    @TestConfiguration
    static class TestTrayConfiguration {
        @Bean
        @Primary
        public SystemTray systemTray() {
            return mock(SystemTray.class);
        }
    }

    @MockitoBean
    private TrayManager trayManager;

    @MockitoBean
    private WorkerService workerService;

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private JobService jobService;

    @Autowired
    private LocalFileRegistry localFileRegistry;

    @Autowired
    private TaskAssignmentService taskAssignmentService;

    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

    private static final String CSV_CONTENT =
            "id,name,sales\n" +
            "1,Alice,100.0\n" +
            "2,Bob,200.0\n";

    private static final String PIPELINE = "SELECT name, COUNT(*) AS cnt FROM data GROUP BY name";
    private static final long CHUNK_SIZE = 67108864L;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
    }

    @Test
    void createJob_validLocalFileId_returns201() throws Exception {
        RegisteredLocalFile file = registerCsv("test.csv", CSV_CONTENT);

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jobId").isNotEmpty());
    }

    @Test
    void createJob_withoutChunkSize_usesConfiguredDefault() throws Exception {
        RegisteredLocalFile file = registerCsv("test.csv", CSV_CONTENT);

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("pipeline", PIPELINE))
                .andExpect(status().isCreated());

        assertThat(jobService.activeJob().chunkSizeBytes()).isEqualTo(32L * 1024 * 1024);
    }

    @Test
    void createJob_storesActiveJob() throws Exception {
        RegisteredLocalFile file = registerCsv("test.csv", CSV_CONTENT);

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());

        assertThat(jobService.hasRunningJob()).isTrue();
    }

    @Test
    void createJob_whenActiveJobExists_returns409() throws Exception {
        RegisteredLocalFile firstFile = registerCsv("first.csv", CSV_CONTENT);
        RegisteredLocalFile secondFile = registerCsv("second.csv", CSV_CONTENT);

        mockMvc.perform(multipart("/jobs")
                .param("fileId", firstFile.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart("/jobs")
                .param("fileId", secondFile.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This node already has an active job"));
    }

    @Test
    void createJob_whenCsvHasNoDataRows_returns400() throws Exception {
        RegisteredLocalFile file = registerCsv("header-only.csv", "id,name,sales\n");

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("CSV file has no data rows"));

        assertThat(jobService.hasRunningJob()).isFalse();
    }

    @Test
    void createJob_tasksHaveValidChunks() throws Exception {
        StringBuilder sb = new StringBuilder("id,name,sales\n");
        for (int i = 0; i < 100; i++) {
            sb.append(i).append(",name").append(i).append(",").append(i * 10.0).append("\n");
        }

        RegisteredLocalFile file = registerCsv("large.csv", sb.toString());

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());

        Job job = jobService.activeJob();
        assertThat(job).isNotNull();
        assertThat(job.tasks()).isNotEmpty();

        for (Task task : job.tasks()) {
            assertThat(task.status()).isEqualTo(TaskStatus.PENDING);
            assertThat(task.assignedWorkerId()).isNull();
            assertThat(task.chunkBoundary().endByte()).isGreaterThan(task.chunkBoundary().startByte());
        }
    }

    @Test
    void createJob_missingFileId_returns400() throws Exception {
        mockMvc.perform(multipart("/jobs")
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createJob_missingPipeline_returns400() throws Exception {
        RegisteredLocalFile file = registerCsv("test.csv", CSV_CONTENT);

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void downloadResult_whenJobIsRunning_returns409() throws Exception {
        createJob();

        mockMvc.perform(get("/jobs/{jobId}/result", jobService.activeJob().jobId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Job result is not ready"));
    }

    @Test
    void getJobProgress_whenJobExists_returnsTaskCounts() throws Exception {
        createJob();
        Job job = jobService.activeJob();

        mockMvc.perform(get("/jobs/{jobId}", job.jobId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(job.jobId().toString()))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.totalTasks").value(job.tasks().size()))
                .andExpect(jsonPath("$.pending").value(job.tasks().size()))
                .andExpect(jsonPath("$.assigned").value(0))
                .andExpect(jsonPath("$.completed").value(0))
                .andExpect(jsonPath("$.failed").value(0));
    }

    @Test
    void getJobProgress_whenJobDoesNotExist_returns404() throws Exception {
        mockMvc.perform(get("/jobs/{jobId}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void cancelJob_whenJobIsRunning_returns204AndCanceledProgress() throws Exception {
        createJob();
        UUID jobId = jobService.activeJob().jobId();

        mockMvc.perform(post("/jobs/{jobId}/cancel", jobId))
                .andExpect(status().isNoContent());

        assertThat(jobService.hasRunningJob()).isFalse();
        mockMvc.perform(get("/jobs/{jobId}", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELED"));
    }

    @Test
    void cancelJob_whenJobDoesNotExist_returns404() throws Exception {
        mockMvc.perform(post("/jobs/{jobId}/cancel", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void downloadResult_whenJobIsCompleted_returnsCsvAttachment() throws Exception {
        createJob();
        completeOnlyTask();

        Job job = jobService.activeJob();
        assertThat(job.status()).isEqualTo(JobStatus.COMPLETED);

        String csv = mockMvc.perform(get("/jobs/{jobId}/result", job.jobId()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"job-" + job.jobId() + "-result.csv\""))
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(csv).contains("name,cnt");
        assertThat(csv).contains("Alice,1");
        assertThat(csv).contains("Bob,1");
    }

    @Test
    void downloadResult_whenJobDoesNotExist_returns404() throws Exception {
        mockMvc.perform(get("/jobs/{jobId}/result", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    private void createJob() throws Exception {
        RegisteredLocalFile file = registerCsv("test.csv", CSV_CONTENT);

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());
    }

    private void completeOnlyTask() {
        UUID workerId = UUID.randomUUID();
        TaskAssignmentResponse assignment = taskAssignmentService.assignNextRemoteTask(workerId).orElseThrow();

        boolean recorded = taskAssignmentService.recordTaskResult(
                assignment.taskId(),
                workerId,
                new QueryResult(
                        List.of("name", "cnt"),
                        List.of("VARCHAR", "BIGINT"),
                        List.of(
                                List.<Object>of("Alice", 1L),
                                List.<Object>of("Bob", 1L)
                        )
                )
        );

        assertThat(recorded).isTrue();
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> assertThat(jobService.activeJob().status()).isEqualTo(JobStatus.COMPLETED));
    }

    private RegisteredLocalFile registerCsv(String fileName, String content) throws Exception {
        Path csv = tempDir.resolve(fileName);
        Files.writeString(csv, content);
        return localFileRegistry.register(csv);
    }
}

package com.amazon.aws.tray_app.job;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.job.JobStatus;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.source.task.Task;
import com.amazon.aws.tray_app.source.task.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.TaskAssignmentService;
import com.amazon.aws.tray_app.source.task.TaskStatus;
import com.amazon.aws.tray_app.tray.TrayManager;
import com.amazon.aws.tray_app.worker.WorkerService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.main.allow-bean-definition-overriding=true")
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
    private TaskAssignmentService taskAssignmentService;

    private MockMvc mockMvc;

    private static final String CSV_CONTENT =
            "id,name,sales\n" +
            "1,Alice,100.0\n" +
            "2,Bob,200.0\n";

    private static final String PIPELINE = "SELECT name, COUNT(*) AS cnt FROM data GROUP BY name";
    private static final long CHUNK_SIZE = 1048576L;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
    }

    @Test
    void createJob_validCsvFile_returns201() throws Exception {
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "test.csv", "text/csv", CSV_CONTENT.getBytes());
        MockMultipartFile pipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(csvFile)
                .file(pipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jobId").isNotEmpty());
    }

    @Test
    void createJob_storesActiveJob() throws Exception {
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "test.csv", "text/csv", CSV_CONTENT.getBytes());
        MockMultipartFile pipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(csvFile)
                .file(pipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());

        assertThat(jobService.hasRunningJob()).isTrue();
    }

    @Test
    void createJob_whenActiveJobExists_returns409() throws Exception {
        MockMultipartFile firstCsvFile = new MockMultipartFile(
                "file", "first.csv", "text/csv", CSV_CONTENT.getBytes());
        MockMultipartFile firstPipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(firstCsvFile)
                .file(firstPipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());

        MockMultipartFile secondCsvFile = new MockMultipartFile(
                "file", "second.csv", "text/csv", CSV_CONTENT.getBytes());
        MockMultipartFile secondPipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(secondCsvFile)
                .file(secondPipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isConflict());
    }

    @Test
    void createJob_whenCsvHasNoDataRows_returns400() throws Exception {
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "header-only.csv", "text/csv", "id,name,sales\n".getBytes());
        MockMultipartFile pipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(csvFile)
                .file(pipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isBadRequest());

        assertThat(jobService.hasRunningJob()).isFalse();
    }

    @Test
    void createJob_tasksHaveValidChunks() throws Exception {
        StringBuilder sb = new StringBuilder("id,name,sales\n");
        for (int i = 0; i < 100; i++) {
            sb.append(i).append(",name").append(i).append(",").append(i * 10.0).append("\n");
        }

        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "large.csv", "text/csv", sb.toString().getBytes());
        MockMultipartFile pipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(csvFile)
                .file(pipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());

        Job job = jobService.activeJob();
        assertThat(job).isNotNull();
        assertThat(job.tasks()).isNotEmpty();

        for (Task task : job.tasks()) {
            assertThat(task.status()).isEqualTo(TaskStatus.PENDING);
            assertThat(task.assignedWorkerId()).isNull();
            assertThat(task.chunk().endByte()).isGreaterThan(task.chunk().startByte());
        }
    }

    @Test
    void createJob_missingFile_returns400() throws Exception {
        MockMultipartFile pipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(pipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createJob_missingPipeline_returns400() throws Exception {
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "test.csv", "text/csv", CSV_CONTENT.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(csvFile)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void downloadResult_whenJobIsRunning_returns409() throws Exception {
        createJob();

        mockMvc.perform(get("/jobs/{jobId}/result", jobService.activeJob().jobId()))
                .andExpect(status().isConflict());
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
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "test.csv", "text/csv", CSV_CONTENT.getBytes());
        MockMultipartFile pipeline = new MockMultipartFile(
                "pipeline", "", "text/plain", PIPELINE.getBytes());

        mockMvc.perform(multipart("/jobs")
                .file(csvFile)
                .file(pipeline)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());
    }

    private void completeOnlyTask() {
        UUID workerId = UUID.randomUUID();
        TaskAssignmentResponse assignment = taskAssignmentService.assignNextTask(workerId).orElseThrow();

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
    }
}

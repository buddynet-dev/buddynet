package com.amazon.aws.tray_app.job;

import com.amazon.aws.tray_app.source.job.Job;
import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.task.Task;
import com.amazon.aws.tray_app.source.task.TaskStatus;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.tray.TrayManager;
import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private JobService jobService;

    @Autowired
    private LocalFileRegistry localFileRegistry;

    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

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
    void createJob_storesJobInQueue() throws Exception {
        RegisteredLocalFile file = registerCsv("test.csv", CSV_CONTENT);

        mockMvc.perform(multipart("/jobs")
                .param("fileId", file.fileId().toString())
                .param("pipeline", PIPELINE)
                .param("chunkSizeBytes", String.valueOf(CHUNK_SIZE)))
                .andExpect(status().isCreated());

        assertThat(jobService.size()).isEqualTo(1);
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

        Job job = jobService.peek();
        assertThat(job).isNotNull();
        assertThat(job.tasks()).isNotEmpty();

        for (Task task : job.tasks()) {
            assertThat(task.status()).isEqualTo(TaskStatus.PENDING);
            assertThat(task.assignedWorkerId()).isNull();
            assertThat(task.chunk().endByte()).isGreaterThan(task.chunk().startByte());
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

    private RegisteredLocalFile registerCsv(String fileName, String content) throws Exception {
        Path csv = tempDir.resolve(fileName);
        Files.writeString(csv, content);
        return localFileRegistry.register(csv);
    }
}

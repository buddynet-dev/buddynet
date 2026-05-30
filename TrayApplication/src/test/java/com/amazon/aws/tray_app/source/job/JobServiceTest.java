package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.Chunk;
import com.amazon.aws.tray_app.source.chunking.ChunkingResult;
import com.amazon.aws.tray_app.source.chunking.CsvChunkerService;
import com.amazon.aws.tray_app.source.file.CsvFilePreparerService;
import com.amazon.aws.tray_app.source.file.UploadedCsvFile;
import com.amazon.aws.tray_app.source.query.PlanningResult;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.task.ResultMergeService;
import com.amazon.aws.tray_app.source.task.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.TaskAssignmentService;
import com.amazon.aws.tray_app.worker.LocalWorkAvailableEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobServiceTest {

    private CsvFilePreparerService csvFilePreparerService;
    private CsvChunkerService csvChunkerService;
    private QueryPlannerService queryPlannerService;
    private TaskAssignmentService taskAssignmentService;
    private ApplicationEventPublisher eventPublisher;
    private JobService jobService;

    @BeforeEach
    void setUp() throws Exception {
        csvFilePreparerService = mock(CsvFilePreparerService.class);
        csvChunkerService = mock(CsvChunkerService.class);
        queryPlannerService = mock(QueryPlannerService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        taskAssignmentService = new TaskAssignmentService(new ResultMergeService(), eventPublisher, Duration.ofSeconds(10));
        jobService = new JobService(csvFilePreparerService, csvChunkerService,
                queryPlannerService, taskAssignmentService, eventPublisher);

        Path filePath = Path.of("data.csv");
        when(csvFilePreparerService.prepare(any()))
                .thenReturn(new UploadedCsvFile(filePath, new CsvSchema(List.of())));
        when(queryPlannerService.plan(any()))
                .thenReturn(new PlanningResult("SELECT * FROM data", "SELECT * FROM partial_results"));
        when(csvChunkerService.computeBoundaries(eq(filePath), eq(10L)))
                .thenReturn(new ChunkingResult(new Chunk(0, 1), List.of(
                        new Chunk(1, 10),
                        new Chunk(10, 20)
                )));
    }

    @Test
    void createJob_createsActiveRunningJobAndStartsTaskAssignment() {
        Job job = createJob();

        assertThat(jobService.activeJob()).isSameAs(job);
        assertThat(jobService.hasRunningJob()).isTrue();
        assertThat(taskAssignmentService.assignNextTask(UUID.randomUUID())).isPresent();
        verify(eventPublisher).publishEvent(any(LocalWorkAvailableEvent.class));
    }

    @Test
    void createJob_whenActiveJobExists_rejectsSecondJob() {
        createJob();

        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "data.csv", "text/csv", "id\n1\n".getBytes());

        assertThatThrownBy(() -> jobService.createJob(csvFile, "SELECT * FROM data", 10L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("active job");
    }

    @Test
    void createJob_whenCsvHasNoDataRows_rejectsJob() throws Exception {
        Path filePath = Path.of("data.csv");
        when(csvChunkerService.computeBoundaries(eq(filePath), eq(10L)))
                .thenReturn(new ChunkingResult(new Chunk(0, 1), List.of()));

        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "data.csv", "text/csv", "id\n".getBytes());

        assertThatThrownBy(() -> jobService.createJob(csvFile, "SELECT * FROM data", 10L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no data rows");
        assertThat(jobService.activeJob()).isNull();
        assertThat(jobService.hasRunningJob()).isFalse();
        assertThat(taskAssignmentService.assignNextTask(UUID.randomUUID())).isEmpty();
        verify(queryPlannerService, never()).plan(any());
    }

    @Test
    void hasRunningJob_returnsFalseAfterAllAssignedTasksComplete() {
        createJob();
        UUID firstWorker = UUID.randomUUID();
        UUID secondWorker = UUID.randomUUID();
        TaskAssignmentResponse firstTask = taskAssignmentService.assignNextTask(firstWorker).orElseThrow();
        TaskAssignmentResponse secondTask = taskAssignmentService.assignNextTask(secondWorker).orElseThrow();

        assertThat(taskAssignmentService.recordTaskResult(firstTask.taskId(), firstWorker, queryResult(1))).isTrue();
        assertThat(taskAssignmentService.recordTaskResult(secondTask.taskId(), secondWorker, queryResult(2))).isTrue();

        assertThat(jobService.activeJob().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(jobService.hasRunningJob()).isFalse();
        assertThat(createJob().status()).isEqualTo(JobStatus.RUNNING);
    }

    private Job createJob() {
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "data.csv", "text/csv", "id\n1\n".getBytes());

        return jobService.createJob(csvFile, "SELECT * FROM data", 10L);
    }

    private static QueryResult queryResult(int id) {
        return new QueryResult(
                List.of("id"),
                List.of("INTEGER"),
                List.of(List.of(id)));
    }
}

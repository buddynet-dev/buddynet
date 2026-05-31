package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.ChunkingResult;
import com.amazon.aws.tray_app.source.chunking.CsvChunkerService;
import com.amazon.aws.tray_app.source.file.CsvFilePreparerService;
import com.amazon.aws.tray_app.source.file.UploadedCsvFile;
import com.amazon.aws.tray_app.source.query.PlanningRequest;
import com.amazon.aws.tray_app.source.query.PlanningResult;
import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import com.amazon.aws.tray_app.source.task.Task;
import com.amazon.aws.tray_app.source.task.TaskAssignmentService;
import com.amazon.aws.tray_app.worker.LocalWorkAvailableEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;

@Service
public class JobService {

    private volatile Job activeJob;

    private final CsvFilePreparerService csvFilePreparerService;
    private final CsvChunkerService csvChunkerService;
    private final QueryPlannerService queryPlannerService;
    private final TaskAssignmentService taskAssignmentService;
    private final ApplicationEventPublisher eventPublisher;

    public JobService(CsvFilePreparerService csvFilePreparerService,
                      CsvChunkerService csvChunkerService,
                      QueryPlannerService queryPlannerService,
                      TaskAssignmentService taskAssignmentService,
                      ApplicationEventPublisher eventPublisher) {
        this.csvFilePreparerService = csvFilePreparerService;
        this.csvChunkerService = csvChunkerService;
        this.queryPlannerService = queryPlannerService;
        this.taskAssignmentService = taskAssignmentService;
        this.eventPublisher = eventPublisher;
    }

    public synchronized Job createJob(MultipartFile csvFile, String pipeline, long chunkSizeBytes) {
        if (activeJob != null && activeJob.status() == JobStatus.RUNNING) {
            throw new IllegalStateException("This node already has an active job");
        }

        try {
            UploadedCsvFile uploadedCsvFile = csvFilePreparerService.prepare(csvFile);

            ChunkingResult chunkingResult = csvChunkerService.computeBoundaries(
                uploadedCsvFile.filePath(), chunkSizeBytes);

            if (chunkingResult.chunks().isEmpty()) {
                throw new IllegalArgumentException("CSV file has no data rows");
            }

            PlanningResult plan = queryPlannerService.plan(
                new PlanningRequest(pipeline, uploadedCsvFile.schema()));

            List<Task> tasks = chunkingResult.chunks().stream()
                .map(chunk -> new Task(UUID.randomUUID(), chunk, plan.perChunkSql()))
                .toList();

            Job job = new Job(UUID.randomUUID(), uploadedCsvFile.filePath(),
                              plan.combineSql(), JobStatus.RUNNING, tasks);
            taskAssignmentService.start(job);
            activeJob = job;
            eventPublisher.publishEvent(new LocalWorkAvailableEvent());
            return job;

        } catch (IOException e) {
            throw new UncheckedIOException("Failed to prepare CSV file", e);
        } catch (InvalidSqlException | NonParallelizableException | SchemaValidationException e) {
            throw new IllegalArgumentException("Invalid job query: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Failed to create job: " + e.getMessage(), e);
        }
    }

    public boolean hasRunningJob() {
        return activeJob != null
                && activeJob.status() == JobStatus.RUNNING;
    }

    public Job activeJob() {
        return activeJob;
    }
}

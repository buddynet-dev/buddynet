package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.ChunkingResult;
import com.amazon.aws.tray_app.source.chunking.CsvChunkerService;
import com.amazon.aws.tray_app.source.file.CsvFilePreparerService;
import com.amazon.aws.tray_app.source.file.UploadedCsvFile;
import com.amazon.aws.tray_app.source.query.PlanningRequest;
import com.amazon.aws.tray_app.source.query.PlanningResult;
import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.task.Task;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

@Service
public class JobService {

    private final ConcurrentLinkedQueue<Job> jobQueue = new ConcurrentLinkedQueue<>();
    private final CsvFilePreparerService csvFilePreparerService;
    private final CsvChunkerService csvChunkerService;
    private final QueryPlannerService queryPlannerService;

    public JobService(CsvFilePreparerService csvFilePreparerService,
                      CsvChunkerService csvChunkerService,
                      QueryPlannerService queryPlannerService) {
        this.csvFilePreparerService = csvFilePreparerService;
        this.csvChunkerService = csvChunkerService;
        this.queryPlannerService = queryPlannerService;
    }

    public Job createJob(MultipartFile csvFile, String pipeline, long chunkSizeBytes) {
        try {
            UploadedCsvFile uploadedCsvFile = csvFilePreparerService.prepare(csvFile);

            PlanningResult plan = queryPlannerService.plan(
                new PlanningRequest(pipeline, uploadedCsvFile.schema()));

            ChunkingResult chunkingResult = csvChunkerService.computeBoundaries(
                uploadedCsvFile.filePath(), chunkSizeBytes);

            List<Task> tasks = chunkingResult.chunks().stream()
                .map(chunk -> new Task(UUID.randomUUID(), chunk, plan.getPerChunkSql()))
                .toList();

            Job job = new Job(UUID.randomUUID(), uploadedCsvFile.filePath(),
                              plan.getCombineSql(), JobStatus.RUNNING, tasks);
            jobQueue.add(job);
            return job;

        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create job: " + e.getMessage(), e);
        }
    }

    public int size() {
        return jobQueue.size();
    }

    public Job peek() {
        return jobQueue.peek();
    }
}

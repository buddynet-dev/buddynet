package com.amazon.aws.tray_app.source.job;

import com.amazon.aws.tray_app.source.chunking.ChunkingResult;
import com.amazon.aws.tray_app.source.chunking.CsvChunkerService;
import com.amazon.aws.tray_app.source.file.local.LocalFileRegistry;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.query.PlanningRequest;
import com.amazon.aws.tray_app.source.query.PlanningResult;
import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.task.Task;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

@Service
public class JobService {

    private final ConcurrentLinkedQueue<Job> jobQueue = new ConcurrentLinkedQueue<>();
    private final LocalFileRegistry localFileRegistry;
    private final CsvChunkerService csvChunkerService;
    private final QueryPlannerService queryPlannerService;

    public JobService(LocalFileRegistry localFileRegistry,
                      CsvChunkerService csvChunkerService,
                      QueryPlannerService queryPlannerService) {
        this.localFileRegistry = localFileRegistry;
        this.csvChunkerService = csvChunkerService;
        this.queryPlannerService = queryPlannerService;
    }

    public Job createJob(UUID fileId, String pipeline, long chunkSizeBytes) {
        RegisteredLocalFile localFile = localFileRegistry.require(fileId);

        try {
            PlanningResult plan = queryPlannerService.plan(
                new PlanningRequest(pipeline, localFile.schema()));

            ChunkingResult chunkingResult = csvChunkerService.computeBoundaries(
                localFile.path(), chunkSizeBytes);

            List<Task> tasks = chunkingResult.chunks().stream()
                .map(chunk -> new Task(UUID.randomUUID(), chunk, plan.perChunkSql()))
                .toList();

            Job job = new Job(UUID.randomUUID(), localFile.path(),
                              plan.combineSql(), JobStatus.RUNNING, tasks);
            jobQueue.add(job);
            return job;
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

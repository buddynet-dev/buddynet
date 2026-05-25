package com.amazon.aws.tray_app.source.service;

import com.amazon.aws.tray_app.source.model.*;
import com.amazon.aws.tray_app.source.query.PlanningRequest;
import com.amazon.aws.tray_app.source.query.PlanningResult;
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
    private final ChunkingService chunkingService;
    private final QueryPlannerService queryPlannerService;

    public JobService(ChunkingService chunkingService, QueryPlannerService queryPlannerService) {
        this.chunkingService = chunkingService;
        this.queryPlannerService = queryPlannerService;
    }

    public Job createJob(MultipartFile csvFile, String pipeline, long chunkSizeBytes) {
        try {
            FileWrapper fileWrapper = FileWrapper.prepare(csvFile);

            PlanningResult plan = queryPlannerService.plan(
                new PlanningRequest(pipeline, fileWrapper.schema()));

            ChunkingResult chunkingResult = chunkingService.computeBoundaries(
                fileWrapper.filePath(), chunkSizeBytes);

            List<Task> tasks = chunkingResult.chunks().stream()
                .map(chunk -> new Task(UUID.randomUUID(), chunk,
                                       plan.getPerChunkSql(), TaskStatus.PENDING, null))
                .toList();

            Job job = new Job(UUID.randomUUID(), fileWrapper.filePath(),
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

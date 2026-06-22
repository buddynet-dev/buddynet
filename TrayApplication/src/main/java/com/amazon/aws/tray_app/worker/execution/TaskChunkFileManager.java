package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.job.JobCanceledEvent;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
import com.amazon.aws.tray_app.source.job.JobFailedEvent;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import com.amazon.aws.tray_app.utils.io.CsvChunkWriteStats;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

/**
 * Materializes local CSV ranges and owns the lifecycle of worker task files.
 *
 * <p>Local files are retained until job completion so cleanup does not inflate
 * the measured job wall time. Remote files are deleted after task execution
 * finishes.</p>
 */
@Component
public class TaskChunkFileManager implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TaskChunkFileManager.class);

    private final TaskMetricsCollector metricsCollector;
    private final CsvChunkStreamWriter csvChunkStreamWriter;
    private final Object localCleanupLock = new Object();
    private final Map<UUID, Queue<Path>> deferredLocalFilesByJob = new HashMap<>();
    private final Set<UUID> terminalLocalJobs = new HashSet<>();
    private UUID activeLocalJobId;
    private final ExecutorService cleanupExecutor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("task-file-cleanup").daemon().factory());

    public TaskChunkFileManager(TaskMetricsCollector metricsCollector,
                                CsvChunkStreamWriter csvChunkStreamWriter) {
        this.metricsCollector = metricsCollector;
        this.csvChunkStreamWriter = csvChunkStreamWriter;
    }

    Path createLocalChunkFile(LocalTaskAssignment task, PhaseStats stats) {
        if (!Files.isReadable(task.sourceFile())) {
            throw new IllegalStateException("Task file is not readable: " + task.sourceFile());
        }

        Path chunkFile = null;
        try {
            long copyStart = System.nanoTime();
            long tempCreateStart = System.nanoTime();
            chunkFile = Files.createTempFile("tray-task-", ".csv");
            recordPhase(task, stats, "local-temp-create", System.nanoTime() - tempCreateStart);

            try (FileChannel output = FileChannel.open(chunkFile, StandardOpenOption.WRITE)) {
                CsvChunkWriteStats writeStats = csvChunkStreamWriter.writeMeasured(
                        task.sourceFile(),
                        task.headerBoundary(),
                        task.chunkBoundary(),
                        output);
                recordPhase(task, stats, "local-header-copy", writeStats.headerCopyNanos());
                recordPhase(task, stats, "local-payload-copy", writeStats.payloadCopyNanos());
            }

            recordPhase(task, stats, "local-chunk-copy", System.nanoTime() - copyStart);
            return chunkFile;
        } catch (IOException e) {
            deleteTempFile(chunkFile);
            throw new UncheckedIOException("Failed to prepare task chunk", e);
        } catch (RuntimeException e) {
            deleteTempFile(chunkFile);
            throw e;
        }
    }

    void markLocalTaskActive(UUID jobId) {
        synchronized (localCleanupLock) {
            activeLocalJobId = jobId;
        }
    }

    Path prepareLocalChunkFile(LocalTaskAssignment task, PhaseStats stats) {
        if (task.preparedChunkFile() != null) {
            if (!Files.isReadable(task.preparedChunkFile())) {
                throw new IllegalStateException(
                        "Prepared task file is not readable: " + task.preparedChunkFile());
            }
            recordPhase(task, stats, "local-prepared-chunk", 0);
            return task.preparedChunkFile();
        }

        markLocalTaskActive(task.jobId());
        return createLocalChunkFile(task, stats);
    }

    void releaseLocalChunkFile(LocalTaskAssignment task, Path chunkFile) {
        if (task.preparedChunkFile() == null) {
            deferLocalCleanup(task.jobId(), chunkFile);
        }
    }

    void deferLocalCleanup(UUID jobId, Path chunkFile) {
        boolean cleanupNow;
        synchronized (localCleanupLock) {
            cleanupNow = terminalLocalJobs.remove(jobId);
            if (!cleanupNow && chunkFile != null) {
                deferredLocalFilesByJob.computeIfAbsent(jobId, ignored -> new ArrayDeque<>())
                        .add(chunkFile);
            }
            if (jobId.equals(activeLocalJobId)) {
                activeLocalJobId = null;
            }
        }

        if (cleanupNow && chunkFile != null) {
            cleanupAsync(() -> deleteTempFile(chunkFile));
        }
    }

    public void cleanupRemoteTaskFile(WorkerTaskAssignment task) {
        if (!task.temporaryChunkFile()) {
            return;
        }
        cleanupAsync(() -> {
            long started = System.nanoTime();
            deleteTempFile(task.chunkFile());
            log.info("Deleted remote task chunk file for task {} in {}ms",
                    shortId(task.taskId()), (System.nanoTime() - started) / 1_000_000);
        });
    }

    @EventListener
    public void onJobCompleted(JobCompletedEvent event) {
        log.info("Scheduling local task chunk cleanup for completed job {}", shortId(event.jobId()));
        scheduleLocalCleanup(event.jobId());
    }

    @EventListener
    public void onJobFailed(JobFailedEvent event) {
        log.info("Scheduling local task chunk cleanup for failed job {}", shortId(event.jobId()));
        scheduleLocalCleanup(event.jobId());
    }

    @EventListener
    public void onJobCanceled(JobCanceledEvent event) {
        log.info("Scheduling local task chunk cleanup for canceled job {}", shortId(event.jobId()));
        scheduleLocalCleanup(event.jobId());
    }

    int deferredLocalFileCount(UUID jobId) {
        synchronized (localCleanupLock) {
            Queue<Path> files = deferredLocalFilesByJob.get(jobId);
            return files == null ? 0 : files.size();
        }
    }

    private void scheduleLocalCleanup(UUID jobId) {
        Queue<Path> files;
        synchronized (localCleanupLock) {
            if (jobId.equals(activeLocalJobId)) {
                terminalLocalJobs.add(jobId);
            }
            files = deferredLocalFilesByJob.remove(jobId);
        }

        if (files != null && !files.isEmpty()) {
            cleanupAsync(() -> cleanupDeferredLocalFiles(jobId, files));
        }
    }

    private void cleanupDeferredLocalFiles(UUID jobId, Queue<Path> files) {
        Path file;
        int deleted = 0;
        long started = System.nanoTime();
        while ((file = files.poll()) != null) {
            deleteTempFile(file);
            deleted++;
        }

        if (deleted > 0) {
            log.info("Deleted {} deferred local task chunk file(s) for job {} in {}ms",
                    deleted, shortId(jobId), (System.nanoTime() - started) / 1_000_000);
        }
    }

    private void cleanupAsync(Runnable cleanup) {
        try {
            cleanupExecutor.execute(cleanup);
        } catch (RejectedExecutionException e) {
            cleanup.run();
        }
    }

    private void recordPhase(LocalTaskAssignment task,
                             PhaseStats stats,
                             String phase,
                             long nanos) {
        metricsCollector.recordTaskPhase(task.taskId(), phase, nanos, true);
        if (stats != null) {
            stats.recordPhase(phase, nanos);
        }
    }

    private void deleteTempFile(Path file) {
        if (file == null) {
            return;
        }

        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Failed to delete task chunk file {}: {}", file, e.getMessage());
        }
    }

    private String shortId(UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

    @Override
    public void destroy() throws InterruptedException {
        cleanupExecutor.shutdown();
        if (!cleanupExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
            cleanupExecutor.shutdownNow();
        }
        Map<UUID, Queue<Path>> remainingFiles;
        synchronized (localCleanupLock) {
            remainingFiles = new HashMap<>(deferredLocalFilesByJob);
            deferredLocalFilesByJob.clear();
            terminalLocalJobs.clear();
            activeLocalJobId = null;
        }
        remainingFiles.forEach(this::cleanupDeferredLocalFiles);
    }
}

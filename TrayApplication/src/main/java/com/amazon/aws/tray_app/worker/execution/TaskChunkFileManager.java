package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.instrumentation.TaskMetricsCollector;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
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
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Materializes local CSV ranges and owns the lifecycle of worker task files.
 *
 * <p>Local files are retained until job completion so cleanup does not inflate
 * the measured job wall time. Remote files are deleted after their result has
 * been reported to the source node.</p>
 */
@Component
public class TaskChunkFileManager implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TaskChunkFileManager.class);

    private final TaskMetricsCollector metricsCollector;
    private final CsvChunkStreamWriter csvChunkStreamWriter;
    private final Queue<Path> deferredLocalFiles = new ConcurrentLinkedQueue<>();
    private final ExecutorService cleanupExecutor = Executors.newSingleThreadExecutor(
            namedThreadFactory("task-file-cleanup"));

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

    void deferLocalCleanup(Path chunkFile) {
        deferredLocalFiles.add(chunkFile);
    }

    void cleanupRemoteTaskFile(WorkerTaskAssignment task) {
        cleanupExecutor.execute(() -> {
            long started = System.nanoTime();
            deleteTempFile(task.chunkFile());
            log.info("Deleted remote task chunk file for task {} after report in {}ms",
                    shortId(task.taskId()), (System.nanoTime() - started) / 1_000_000);
        });
    }

    @EventListener
    public void onJobCompleted(JobCompletedEvent event) {
        cleanupExecutor.execute(this::cleanupDeferredLocalFiles);
    }

    private void cleanupDeferredLocalFiles() {
        Path file;
        int deleted = 0;
        long started = System.nanoTime();
        while ((file = deferredLocalFiles.poll()) != null) {
            deleteTempFile(file);
            deleted++;
        }

        if (deleted > 0) {
            log.info("Deleted {} deferred local task chunk file(s) after job completion in {}ms",
                    deleted, (System.nanoTime() - started) / 1_000_000);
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

    private String shortId(java.util.UUID id) {
        return id == null ? "none" : id.toString().substring(0, 8);
    }

    private static ThreadFactory namedThreadFactory(String threadName) {
        return runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        };
    }

    @Override
    public void destroy() throws InterruptedException {
        cleanupExecutor.shutdown();
        if (!cleanupExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
            cleanupExecutor.shutdownNow();
        }
        cleanupDeferredLocalFiles();
    }
}

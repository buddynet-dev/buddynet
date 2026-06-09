package com.amazon.aws.tray_app.worker.execution;

import com.amazon.aws.tray_app.instrumentation.PhaseStats;
import com.amazon.aws.tray_app.source.task.dto.LocalTaskAssignment;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.springframework.stereotype.Service;

import java.nio.file.Path;

/**
 * Coordinates task input preparation with DuckDB execution.
 *
 * <p>Chunk file ownership and cleanup live in {@link TaskChunkFileManager};
 * connection reuse and SQL execution live in {@link DuckDbTaskExecutor}. This
 * service only selects the local or remote execution path.</p>
 */
@Service
public class TaskExecutionService {

    private final TaskChunkFileManager chunkFileManager;
    private final DuckDbTaskExecutor duckDbTaskExecutor;

    public TaskExecutionService(TaskChunkFileManager chunkFileManager,
                                DuckDbTaskExecutor duckDbTaskExecutor) {
        this.chunkFileManager = chunkFileManager;
        this.duckDbTaskExecutor = duckDbTaskExecutor;
    }

    public QueryResult executeLocal(LocalTaskAssignment task, PhaseStats stats) {
        chunkFileManager.markLocalTaskActive(task.jobId());
        Path chunkFile = null;
        try {
            chunkFile = chunkFileManager.createLocalChunkFile(task, stats);
            return duckDbTaskExecutor.execute(
                    task.taskId(),
                    chunkFile,
                    task.schema(),
                    task.perChunkSql(),
                    true,
                    stats);
        } finally {
            chunkFileManager.deferLocalCleanup(task.jobId(), chunkFile);
        }
    }

    public QueryResult executeRemote(WorkerTaskAssignment task, PhaseStats stats) {
        try {
            return duckDbTaskExecutor.execute(
                    task.taskId(),
                    task.chunkFile(),
                    task.schema(),
                    task.perChunkSql(),
                    false,
                    stats);
        } finally {
            chunkFileManager.cleanupRemoteTaskFile(task);
        }
    }

    public void discardRemote(WorkerTaskAssignment task) {
        chunkFileManager.cleanupRemoteTaskFile(task);
    }
}

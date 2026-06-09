package com.amazon.aws.tray_app.worker.recovery;

import com.amazon.aws.tray_app.worker.assignment.ClaimTaskService;
import com.amazon.aws.tray_app.worker.assignment.TaskReleaseOutcome;
import com.amazon.aws.tray_app.worker.assignment.WorkerTaskAssignment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Releases yielded remote assignments without blocking normal worker execution.
 *
 * <p>Release requests are retried on one bounded background executor. If the
 * queue is saturated or all attempts fail, the source assignment timeout
 * remains the final recovery mechanism.</p>
 */
@Component
public class RemoteTaskReleaseRecovery implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RemoteTaskReleaseRecovery.class);
    private static final int RELEASE_ATTEMPTS = 3;
    private static final long RELEASE_RETRY_DELAY_MS = 100;
    private static final int MAX_PENDING_RELEASES = 32;

    private final ClaimTaskService claimTaskService;
    private final ThreadPoolExecutor releaseExecutor = new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(MAX_PENDING_RELEASES),
            namedThreadFactory("remote-release-recovery"),
            new ThreadPoolExecutor.AbortPolicy());

    public RemoteTaskReleaseRecovery(ClaimTaskService claimTaskService) {
        this.claimTaskService = claimTaskService;
    }

    public void releaseAsync(String sourceUrl, WorkerTaskAssignment task) {
        try {
            releaseExecutor.execute(() -> releaseWithRetry(sourceUrl, task));
        } catch (RejectedExecutionException e) {
            log.warn("Could not schedule release for remote task {}; source timeout will recover the assignment",
                    shortId(task.taskId()));
        }
    }

    private void releaseWithRetry(String sourceUrl, WorkerTaskAssignment task) {
        for (int attempt = 1; attempt <= RELEASE_ATTEMPTS; attempt++) {
            TaskReleaseOutcome outcome = claimTaskService.releaseTask(sourceUrl, task);
            if (outcome == TaskReleaseOutcome.RELEASED) {
                log.info("Released remote task {} on attempt {}", shortId(task.taskId()), attempt);
                return;
            }
            if (outcome == TaskReleaseOutcome.REJECTED) {
                log.warn("Source rejected release for remote task {}; assignment will not be retried",
                        shortId(task.taskId()));
                return;
            }

            if (attempt < RELEASE_ATTEMPTS && !waitBeforeRetry(task.taskId())) {
                return;
            }
        }

        log.warn("Could not release remote task {} after {} attempts; source timeout will recover the assignment",
                shortId(task.taskId()), RELEASE_ATTEMPTS);
    }

    private boolean waitBeforeRetry(UUID taskId) {
        try {
            Thread.sleep(RELEASE_RETRY_DELAY_MS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Remote task {} release recovery was interrupted", shortId(taskId));
            return false;
        }
    }

    @Override
    public void destroy() throws InterruptedException {
        releaseExecutor.shutdown();
        if (!releaseExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
            releaseExecutor.shutdownNow();
        }
    }

    private static ThreadFactory namedThreadFactory(String threadName) {
        return runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        };
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}

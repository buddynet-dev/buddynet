package com.amazon.aws.tray_app.worker.discovery;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tracks source-node URLs the worker can poll for remotely available tasks.
 *
 * <p>The latest heartbeat set decides which active job sources are still valid.
 * The queue is the worker's local drain order for polling those source nodes.</p>
 */
public class SourcePollingQueue {

    private final Queue<String> queuedSourceUrls = new ArrayDeque<>();
    private final Object sourceUrlLock = new Object();
    private final AtomicReference<Set<String>> latestSourceUrls = new AtomicReference<>(Set.of());

    public boolean refresh(List<String> sourceUrls, String activeSourceUrl) {
        Set<String> latestSources = Set.copyOf(sourceUrls);
        Set<String> previousSources = latestSourceUrls.getAndSet(latestSources);
        List<String> shuffledSources = new ArrayList<>(sourceUrls);
        Collections.shuffle(shuffledSources);

        synchronized (sourceUrlLock) {
            queuedSourceUrls.removeIf(sourceUrl -> !latestSources.contains(sourceUrl));
            for (String sourceUrl : shuffledSources) {
                if (!sourceUrl.equals(activeSourceUrl) && !queuedSourceUrls.contains(sourceUrl)) {
                    queuedSourceUrls.offer(sourceUrl);
                }
            }
        }

        return !previousSources.equals(latestSources);
    }

    public void clear() {
        latestSourceUrls.set(Set.of());
        synchronized (sourceUrlLock) {
            queuedSourceUrls.clear();
        }
    }

    public boolean hasQueuedSources() {
        synchronized (sourceUrlLock) {
            return !queuedSourceUrls.isEmpty();
        }
    }

    public String poll() {
        synchronized (sourceUrlLock) {
            return queuedSourceUrls.poll();
        }
    }

    public boolean isAdvertisedSource(String sourceUrl) {
        return latestSourceUrls.get().contains(sourceUrl);
    }

    public boolean requeueIfAdvertisedSource(String sourceUrl) {
        if (!isAdvertisedSource(sourceUrl)) {
            return false;
        }

        synchronized (sourceUrlLock) {
            if (queuedSourceUrls.contains(sourceUrl)) {
                return false;
            }
            queuedSourceUrls.offer(sourceUrl);
            return true;
        }
    }
}

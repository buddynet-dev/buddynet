package com.amazon.aws.tray_app.worker.discovery;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tracks source-node URLs the worker can poll for remotely available tasks.
 *
 * <p>Heartbeats add sources to the known set. Sources remain pollable through
 * registry gaps and are removed only after a direct terminal response.</p>
 */
public class SourcePollingQueue {

    private final Queue<String> queuedSourceUrls = new ArrayDeque<>();
    private final Object sourceUrlLock = new Object();
    private final AtomicReference<Set<String>> latestSourceUrls = new AtomicReference<>(Set.of());
    private final Map<String, Long> readyAtMillis = new HashMap<>();

    public boolean merge(List<String> sourceUrls, String activeSourceUrl) {
        List<String> shuffledSources = new ArrayList<>(sourceUrls);
        Collections.shuffle(shuffledSources);

        synchronized (sourceUrlLock) {
            Set<String> previousSources = latestSourceUrls.get();
            Set<String> updatedSources = new HashSet<>(previousSources);
            updatedSources.addAll(sourceUrls);
            latestSourceUrls.set(Set.copyOf(updatedSources));
            for (String sourceUrl : shuffledSources) {
                if (!sourceUrl.equals(activeSourceUrl) && !queuedSourceUrls.contains(sourceUrl)) {
                    queuedSourceUrls.offer(sourceUrl);
                }
            }
            return !previousSources.equals(updatedSources);
        }
    }

    public boolean requeueKnownSources(String activeSourceUrl) {
        synchronized (sourceUrlLock) {
            boolean changed = false;
            for (String sourceUrl : latestSourceUrls.get()) {
                if (!sourceUrl.equals(activeSourceUrl)
                        && !queuedSourceUrls.contains(sourceUrl)) {
                    queuedSourceUrls.offer(sourceUrl);
                    changed = true;
                }
            }
            return changed;
        }
    }

    public void clear() {
        latestSourceUrls.set(Set.of());
        synchronized (sourceUrlLock) {
            queuedSourceUrls.clear();
            readyAtMillis.clear();
        }
    }

    public void remove(String sourceUrl) {
        synchronized (sourceUrlLock) {
            Set<String> updatedSources = new HashSet<>(latestSourceUrls.get());
            updatedSources.remove(sourceUrl);
            latestSourceUrls.set(Set.copyOf(updatedSources));
            queuedSourceUrls.removeIf(sourceUrl::equals);
            readyAtMillis.remove(sourceUrl);
        }
    }

    public boolean hasQueuedSources() {
        synchronized (sourceUrlLock) {
            return !queuedSourceUrls.isEmpty();
        }
    }

    public String poll() {
        synchronized (sourceUrlLock) {
            int candidates = queuedSourceUrls.size();
            long now = System.currentTimeMillis();
            for (int index = 0; index < candidates; index++) {
                String sourceUrl = queuedSourceUrls.poll();
                if (sourceUrl == null) {
                    return null;
                }
                if (readyAtMillis.getOrDefault(sourceUrl, 0L) <= now) {
                    readyAtMillis.remove(sourceUrl);
                    return sourceUrl;
                }
                queuedSourceUrls.offer(sourceUrl);
            }
            return null;
        }
    }

    public boolean isAdvertisedSource(String sourceUrl) {
        return latestSourceUrls.get().contains(sourceUrl);
    }

    public Set<String> advertisedSourceUrls() {
        return latestSourceUrls.get();
    }

    public boolean requeueIfAdvertisedSource(String sourceUrl) {
        if (!isAdvertisedSource(sourceUrl)) {
            return false;
        }

        synchronized (sourceUrlLock) {
            if (queuedSourceUrls.contains(sourceUrl)) {
                return false;
            }
            readyAtMillis.remove(sourceUrl);
            queuedSourceUrls.offer(sourceUrl);
            return true;
        }
    }

    public boolean requeueAfter(String sourceUrl, long delayMillis) {
        if (!isAdvertisedSource(sourceUrl)) {
            return false;
        }
        synchronized (sourceUrlLock) {
            readyAtMillis.put(
                    sourceUrl,
                    System.currentTimeMillis() + Math.max(0, delayMillis));
            if (!queuedSourceUrls.contains(sourceUrl)) {
                queuedSourceUrls.offer(sourceUrl);
            }
            return true;
        }
    }

    public long millisUntilNextReady() {
        synchronized (sourceUrlLock) {
            long now = System.currentTimeMillis();
            return queuedSourceUrls.stream()
                    .mapToLong(sourceUrl ->
                            Math.max(0, readyAtMillis.getOrDefault(sourceUrl, now) - now))
                    .min()
                    .orElse(0);
        }
    }
}

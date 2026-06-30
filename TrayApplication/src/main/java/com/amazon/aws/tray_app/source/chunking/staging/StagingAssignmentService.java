package com.amazon.aws.tray_app.source.chunking.staging;

import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunk;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
import com.amazon.aws.tray_app.source.job.JobFailedEvent;
import com.amazon.aws.tray_app.config.SourceProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Reserves ready staging chunks and remembers which worker cached each chunk.
 *
 * <p>Cache ownership remains valid through staging and execution, then clears
 * when the job completes or fails.</p>
 */
@Service
public class StagingAssignmentService {

    private final PreparedCsvChunkService preparedCsvChunkService;
    private final Duration reservationTimeout;
    private final Duration workerInactivityTimeout;
    private final Map<StagingChunkId, Assignment> assignments = new HashMap<>();
    private final Map<UUID, WorkerAllocation> activeWorkers = new HashMap<>();

    @Autowired
    public StagingAssignmentService(PreparedCsvChunkService preparedCsvChunkService,
                                    SourceProperties sourceProperties) {
        this(preparedCsvChunkService,
                sourceProperties.getStaging().getAssignmentTimeout(),
                sourceProperties.getStaging().getWorkerInactivityTimeout());
    }

    public StagingAssignmentService(
            PreparedCsvChunkService preparedCsvChunkService,
            Duration reservationTimeout,
            Duration workerInactivityTimeout) {
        this.preparedCsvChunkService = Objects.requireNonNull(
                preparedCsvChunkService,
                "preparedCsvChunkService");
        if (reservationTimeout == null || reservationTimeout.isNegative()) {
            throw new IllegalArgumentException(
                    "reservationTimeout must not be negative");
        }
        if (workerInactivityTimeout == null
                || workerInactivityTimeout.isZero()
                || workerInactivityTimeout.isNegative()) {
            throw new IllegalArgumentException(
                    "workerInactivityTimeout must be positive");
        }
        this.reservationTimeout = reservationTimeout;
        this.workerInactivityTimeout = workerInactivityTimeout;
    }

    public synchronized void recordWorkerPoll(UUID workerId,
                                              boolean acceptsStaging) {
        Objects.requireNonNull(workerId, "workerId");
        Instant now = Instant.now();
        removeInactiveWorkers(now);
        if (!acceptsStaging) {
            activeWorkers.remove(workerId);
            return;
        }
        rememberActiveWorker(workerId, now);
    }

    public synchronized Optional<PreparedCsvChunk> reserveNext(
            UUID workerId,
            long maxChunkBytes) {
        if (maxChunkBytes < 0) {
            throw new IllegalArgumentException(
                    "maxChunkBytes must not be negative");
        }
        Instant now = Instant.now();
        removeInactiveWorkers(now);
        rememberActiveWorker(workerId, now);
        removeStaleAssignments(now);

        Optional<PreparedCsvChunk> existing = assignments.entrySet().stream()
                .filter(entry -> entry.getValue().workerId().equals(workerId))
                .filter(entry -> !entry.getValue().cached())
                .map(Map.Entry::getKey)
                .map(preparedCsvChunkService::readyChunk)
                .flatMap(Optional::stream)
                .filter(this::isRemoteEligible)
                .filter(chunk -> chunk.sizeBytes() <= maxChunkBytes)
                .findFirst();
        if (existing.isPresent()) {
            assignments.put(
                    existing.get().id(),
                    new Assignment(workerId, now, false));
            return existing;
        }

        if (!hasFewestAssignedChunks(workerId)) {
            return Optional.empty();
        }

        return preparedCsvChunkService.manifests().stream()
                .flatMap(manifest -> manifest.readyChunks().stream()
                        .filter(manifest::isRemoteEligible))
                .filter(chunk -> !assignments.containsKey(chunk.id()))
                .filter(chunk -> chunk.sizeBytes() <= maxChunkBytes)
                .findFirst()
                .map(chunk -> {
                    assignments.put(
                            chunk.id(),
                            new Assignment(workerId, now, false));
                    addAssignedChunk(workerId);
                    return chunk;
                });
    }

    public synchronized boolean acknowledge(UUID workerId, StagingChunkId chunkId) {
        Assignment assignment = assignments.get(chunkId);
        if (assignment == null
                || !assignment.workerId().equals(workerId)
                || preparedCsvChunkService.readyChunk(chunkId).isEmpty()) {
            removeAssignment(chunkId);
            return false;
        }
        assignments.put(
                chunkId,
                new Assignment(workerId, assignment.assignedAt(), true));
        return true;
    }

    public synchronized void evict(UUID workerId, StagingChunkId chunkId) {
        Assignment assignment = assignments.get(chunkId);
        if (assignment != null && assignment.workerId().equals(workerId)) {
            removeAssignment(chunkId);
        }
    }

    public synchronized void evictBundle(UUID workerId, StagingBundleId bundleId) {
        removeAssignmentsIf(entry ->
                entry.getValue().workerId().equals(workerId)
                        && entry.getKey().fileId().equals(bundleId.fileId())
                        && entry.getKey().generationId().equals(bundleId.generationId()));
    }

    public synchronized void evictAll(UUID workerId) {
        removeAssignmentsIf(entry ->
                entry.getValue().workerId().equals(workerId));
        activeWorkers.remove(workerId);
    }

    public boolean hasWorkerVisibleWork() {
        return preparedCsvChunkService.hasWorkerVisibleWork();
    }

    public synchronized boolean isCachedBy(UUID workerId, StagingChunkId chunkId) {
        if (chunkId == null) {
            return false;
        }
        Assignment assignment = assignments.get(chunkId);
        if (assignment != null
                && preparedCsvChunkService.readyChunk(chunkId).isEmpty()) {
            removeAssignment(chunkId);
            return false;
        }
        return assignment != null
                && assignment.cached()
                && assignment.workerId().equals(workerId);
    }

    public synchronized boolean isAssigned(StagingChunkId chunkId) {
        if (chunkId == null) {
            return false;
        }
        Assignment assignment = assignments.get(chunkId);
        if (assignment != null
                && preparedCsvChunkService.readyChunk(chunkId).isEmpty()) {
            removeAssignment(chunkId);
            return false;
        }
        return assignment != null;
    }

    public synchronized void release(UUID workerId, StagingChunkId chunkId) {
        Assignment assignment = assignments.get(chunkId);
        if (assignment != null
                && !assignment.cached()
                && assignment.workerId().equals(workerId)) {
            removeAssignment(chunkId);
        }
    }

    public synchronized boolean evictTimedOutTask(StagingChunkId chunkId) {
        return chunkId != null && removeAssignment(chunkId);
    }

    public synchronized void invalidateFile(UUID fileId) {
        removeAssignmentsIf(entry -> entry.getKey().fileId().equals(fileId));
    }

    private boolean isRemoteEligible(PreparedCsvChunk chunk) {
        return preparedCsvChunkService.manifests().stream()
                .filter(manifest -> manifest.fileId().equals(chunk.id().fileId())
                        && manifest.generationId().equals(chunk.id().generationId()))
                .findFirst()
                .map(manifest -> manifest.isRemoteEligible(chunk))
                .orElse(false);
    }

    @EventListener
    public synchronized void onJobCompleted(JobCompletedEvent event) {
        assignments.clear();
        activeWorkers.clear();
    }

    @EventListener
    public synchronized void onJobFailed(JobFailedEvent event) {
        assignments.clear();
        activeWorkers.clear();
    }

    private void removeStaleAssignments(Instant now) {
        Set<StagingChunkId> currentChunks = preparedCsvChunkService.manifests().stream()
                .flatMap(manifest -> manifest.readyChunks().stream())
                .map(PreparedCsvChunk::id)
                .collect(Collectors.toSet());
        Instant cutoff = now.minus(reservationTimeout);
        removeAssignmentsIf(entry ->
                !currentChunks.contains(entry.getKey())
                        || (!entry.getValue().cached()
                        && entry.getValue().assignedAt().isBefore(cutoff)));
    }

    private void rememberActiveWorker(UUID workerId, Instant now) {
        Objects.requireNonNull(workerId, "workerId");
        WorkerAllocation allocation = activeWorkers.computeIfAbsent(
                workerId,
                ignored -> new WorkerAllocation(assignedChunksFor(workerId)));
        allocation.lastSeenAt = now;
    }

    private void removeInactiveWorkers(Instant now) {
        Set<UUID> inactiveWorkers = activeWorkers.entrySet().stream()
                .filter(entry -> entry.getValue().lastSeenAt != null)
                .filter(entry -> entry.getValue().lastSeenAt
                        .plus(workerInactivityTimeout)
                        .isBefore(now))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        if (inactiveWorkers.isEmpty()) {
            return;
        }
        inactiveWorkers.forEach(activeWorkers::remove);
    }

    private boolean hasFewestAssignedChunks(UUID workerId) {
        WorkerAllocation allocation = activeWorkers.get(workerId);
        if (allocation == null) {
            return false;
        }
        long minimumAssignedChunks = activeWorkers.values().stream()
                .mapToLong(worker -> worker.assignedChunks)
                .min()
                .orElse(0);
        return allocation.assignedChunks == minimumAssignedChunks;
    }

    private void addAssignedChunk(UUID workerId) {
        WorkerAllocation allocation = activeWorkers.get(workerId);
        if (allocation != null) {
            allocation.assignedChunks++;
        }
    }

    private void removeAssignedChunk(UUID workerId) {
        WorkerAllocation allocation = activeWorkers.get(workerId);
        if (allocation != null) {
            allocation.assignedChunks = Math.max(
                    0,
                    allocation.assignedChunks - 1);
        }
    }

    private long assignedChunksFor(UUID workerId) {
        return assignments.values().stream()
                .filter(assignment -> assignment.workerId().equals(workerId))
                .count();
    }

    private boolean removeAssignment(StagingChunkId chunkId) {
        Assignment removed = assignments.remove(chunkId);
        if (removed == null) {
            return false;
        }
        removeAssignedChunk(removed.workerId());
        return true;
    }

    private void removeAssignmentsIf(
            Predicate<Map.Entry<StagingChunkId, Assignment>> predicate) {
        var iterator = assignments.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<StagingChunkId, Assignment> entry = iterator.next();
            if (predicate.test(entry)) {
                removeAssignedChunk(entry.getValue().workerId());
                iterator.remove();
            }
        }
    }

    private record Assignment(
            UUID workerId,
            Instant assignedAt,
            boolean cached
    ) {
    }

    private static final class WorkerAllocation {
        private Instant lastSeenAt;
        private long assignedChunks;

        private WorkerAllocation(long assignedChunks) {
            this.assignedChunks = assignedChunks;
        }
    }
}

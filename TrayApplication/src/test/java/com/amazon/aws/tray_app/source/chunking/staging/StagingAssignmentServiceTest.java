package com.amazon.aws.tray_app.source.chunking.staging;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunk;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkManifest;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.tray_app.source.chunking.preparation.PreparedCsvPreparationStatus;
import com.amazon.aws.tray_app.source.job.JobCompletedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StagingAssignmentServiceTest {

    private PreparedCsvChunkService preparedCsvChunkService;
    private StagingAssignmentService assignmentService;
    private PreparedCsvChunk chunk;

    @BeforeEach
    void setUp() {
        preparedCsvChunkService = mock(PreparedCsvChunkService.class);
        assignmentService = new StagingAssignmentService(
                preparedCsvChunkService,
                Duration.ofSeconds(30),
                Duration.ofSeconds(5));

        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagingChunkId chunkId = new StagingChunkId(fileId, generationId, 0);
        chunk = new PreparedCsvChunk(
                chunkId,
                new ChunkBoundary(1, 10),
                Path.of("chunk-0.csv"),
                9);
        PreparedCsvChunkManifest manifest = new PreparedCsvChunkManifest(
                fileId,
                generationId,
                Path.of("source.csv"),
                10,
                1,
                PreparedCsvPreparationStatus.PREPARING,
                Optional.of(new ChunkBoundary(0, 1)),
                1,
                0,
                List.of(chunk),
                Optional.empty());
        when(preparedCsvChunkService.manifests()).thenReturn(List.of(manifest));
        when(preparedCsvChunkService.readyChunk(chunkId))
                .thenReturn(Optional.of(chunk));
    }

    @Test
    void reserveNext_keepsInFlightChunkWithSameWorker() {
        UUID workerId = UUID.randomUUID();

        assertThat(assignmentService.reserveNext(workerId, Long.MAX_VALUE))
                .contains(chunk);
        assertThat(assignmentService.isAssigned(chunk.id())).isTrue();
        assertThat(assignmentService.reserveNext(workerId, Long.MAX_VALUE))
                .contains(chunk);
        assertThat(assignmentService.reserveNext(
                UUID.randomUUID(),
                Long.MAX_VALUE)).isEmpty();
    }

    @Test
    void reserveNext_assignsFirstChunkWithoutEnrollmentDelay() {
        StagingAssignmentService immediateService = new StagingAssignmentService(
                preparedCsvChunkService,
                Duration.ofSeconds(30),
                Duration.ofSeconds(5));

        assertThat(immediateService.reserveNext(UUID.randomUUID(), Long.MAX_VALUE))
                .contains(chunk);
        assertThat(immediateService.isAssigned(chunk.id())).isTrue();
    }

    @Test
    void reserveNext_extraPollsDoNotTakeAnotherActiveWorkersFirstChunk() {
        UUID fastWorker = UUID.randomUUID();
        UUID slowerWorker = UUID.randomUUID();
        PreparedCsvChunk secondChunk = preparedChunk(1, 10, 20);
        configureManifest(List.of(chunk, secondChunk), 0);
        assignmentService.recordWorkerPoll(fastWorker, true);
        assignmentService.recordWorkerPoll(slowerWorker, true);

        assertThat(assignmentService.reserveNext(fastWorker, Long.MAX_VALUE))
                .contains(chunk);
        assignmentService.acknowledge(fastWorker, chunk.id());

        assertThat(assignmentService.reserveNext(fastWorker, Long.MAX_VALUE))
                .isEmpty();
        assertThat(assignmentService.reserveNext(slowerWorker, Long.MAX_VALUE))
                .contains(secondChunk);
    }

    @Test
    void reserveNext_allowsWorkersToDownloadDifferentChunksConcurrently() {
        UUID firstWorker = UUID.randomUUID();
        UUID secondWorker = UUID.randomUUID();
        PreparedCsvChunk secondChunk = preparedChunk(1, 10, 20);
        configureManifest(List.of(chunk, secondChunk), 0);
        assignmentService.recordWorkerPoll(firstWorker, true);
        assignmentService.recordWorkerPoll(secondWorker, true);

        assertThat(assignmentService.reserveNext(firstWorker, Long.MAX_VALUE))
                .contains(chunk);
        assertThat(assignmentService.reserveNext(secondWorker, Long.MAX_VALUE))
                .contains(secondChunk);
    }

    @Test
    void reserveNext_allowsFastWorkerToMoveAheadAfterOthersHaveWork() {
        UUID firstWorker = UUID.randomUUID();
        UUID secondWorker = UUID.randomUUID();
        PreparedCsvChunk secondChunk = preparedChunk(1, 10, 20);
        PreparedCsvChunk thirdChunk = preparedChunk(2, 20, 30);
        configureManifest(List.of(chunk, secondChunk, thirdChunk), 0);
        assignmentService.recordWorkerPoll(firstWorker, true);
        assignmentService.recordWorkerPoll(secondWorker, true);

        assertThat(assignmentService.reserveNext(firstWorker, Long.MAX_VALUE))
                .contains(chunk);
        assignmentService.acknowledge(firstWorker, chunk.id());
        assertThat(assignmentService.reserveNext(secondWorker, Long.MAX_VALUE))
                .contains(secondChunk);

        assertThat(assignmentService.reserveNext(firstWorker, Long.MAX_VALUE))
                .contains(thirdChunk);
    }

    @Test
    void inactiveWorkerKeepsReservedChunkUntilReservationTimeout()
            throws InterruptedException {
        StagingAssignmentService shortInactivityService =
                new StagingAssignmentService(
                        preparedCsvChunkService,
                        Duration.ofSeconds(30),
                        Duration.ofMillis(1));
        UUID slowWorker = UUID.randomUUID();
        UUID otherWorker = UUID.randomUUID();
        PreparedCsvChunk secondChunk = preparedChunk(1, 10, 20);
        configureManifest(List.of(chunk, secondChunk), 0);

        assertThat(shortInactivityService.reserveNext(slowWorker, Long.MAX_VALUE))
                .contains(chunk);
        Thread.sleep(10);

        assertThat(shortInactivityService.reserveNext(otherWorker, Long.MAX_VALUE))
                .contains(secondChunk);
        assertThat(shortInactivityService.acknowledge(slowWorker, chunk.id()))
                .isTrue();
    }

    @Test
    void acknowledgedChunkRemainsOwnedUntilWorkerEvictsIt() {
        UUID firstWorker = UUID.randomUUID();
        UUID secondWorker = UUID.randomUUID();
        assignmentService.reserveNext(firstWorker, Long.MAX_VALUE);

        assertThat(assignmentService.acknowledge(firstWorker, chunk.id())).isTrue();
        assertThat(assignmentService.isCachedBy(firstWorker, chunk.id())).isTrue();
        assertThat(assignmentService.reserveNext(secondWorker, Long.MAX_VALUE))
                .isEmpty();

        assignmentService.evict(firstWorker, chunk.id());

        assertThat(assignmentService.isCachedBy(firstWorker, chunk.id())).isFalse();
        assertThat(assignmentService.isAssigned(chunk.id())).isFalse();
        assertThat(assignmentService.reserveNext(secondWorker, Long.MAX_VALUE))
                .contains(chunk);
    }

    @Test
    void evictBundle_releasesEveryChunkOwnedForFileGeneration() {
        UUID workerId = UUID.randomUUID();
        StagingChunkId secondChunkId = new StagingChunkId(
                chunk.id().fileId(),
                chunk.id().generationId(),
                1);
        PreparedCsvChunk secondChunk = new PreparedCsvChunk(
                secondChunkId,
                new ChunkBoundary(10, 20),
                Path.of("chunk-1.csv"),
                10);
        PreparedCsvChunkManifest manifest = new PreparedCsvChunkManifest(
                chunk.id().fileId(),
                chunk.id().generationId(),
                Path.of("source.csv"),
                20,
                1,
                PreparedCsvPreparationStatus.PREPARING,
                Optional.of(new ChunkBoundary(0, 1)),
                2,
                0,
                List.of(chunk, secondChunk),
                Optional.empty());
        when(preparedCsvChunkService.manifests()).thenReturn(List.of(manifest));
        when(preparedCsvChunkService.readyChunk(secondChunkId))
                .thenReturn(Optional.of(secondChunk));
        assignmentService.reserveNext(workerId, Long.MAX_VALUE);
        assignmentService.acknowledge(workerId, chunk.id());
        assignmentService.reserveNext(workerId, Long.MAX_VALUE);
        assignmentService.acknowledge(workerId, secondChunkId);

        assignmentService.evictBundle(
                workerId,
                StagingBundleId.from(chunk.id()));

        assertThat(assignmentService.isCachedBy(workerId, chunk.id())).isFalse();
        assertThat(assignmentService.isCachedBy(workerId, secondChunkId)).isFalse();
    }

    @Test
    void evictTimedOutTask_releasesChunkForReassignment() {
        UUID workerId = UUID.randomUUID();
        assignmentService.reserveNext(workerId, Long.MAX_VALUE);
        assignmentService.acknowledge(workerId, chunk.id());

        assertThat(assignmentService.evictTimedOutTask(chunk.id())).isTrue();

        assertThat(assignmentService.isAssigned(chunk.id())).isFalse();
        assertThat(assignmentService.reserveNext(
                UUID.randomUUID(),
                Long.MAX_VALUE)).contains(chunk);
    }

    @Test
    void evictAll_clearsEveryChunkOwnedByWorker() {
        UUID workerId = UUID.randomUUID();
        assignmentService.reserveNext(workerId, Long.MAX_VALUE);
        assignmentService.acknowledge(workerId, chunk.id());

        assignmentService.evictAll(workerId);

        assertThat(assignmentService.isCachedBy(workerId, chunk.id())).isFalse();
    }

    @Test
    void hasWorkerVisibleWork_delegatesToPreparedChunkService() {
        when(preparedCsvChunkService.hasWorkerVisibleWork()).thenReturn(true);

        assertThat(assignmentService.hasWorkerVisibleWork()).isTrue();
    }

    @Test
    void reserveNext_skipsChunksLargerThanWorkerCapacity() {
        assertThat(assignmentService.reserveNext(
                UUID.randomUUID(),
                chunk.sizeBytes() - 1)).isEmpty();
    }

    @Test
    void reserveNext_skipsSourceOwnedChunks() {
        UUID fileId = UUID.randomUUID();
        UUID generationId = UUID.randomUUID();
        StagingChunkId localChunkId =
                new StagingChunkId(fileId, generationId, 0);
        PreparedCsvChunk localChunk = new PreparedCsvChunk(
                localChunkId,
                new ChunkBoundary(1, 10),
                Path.of("local.csv"),
                9);
        PreparedCsvChunkManifest manifest = new PreparedCsvChunkManifest(
                fileId,
                generationId,
                Path.of("source.csv"),
                10,
                1,
                PreparedCsvPreparationStatus.COMPLETED,
                Optional.of(new ChunkBoundary(0, 1)),
                1,
                1,
                List.of(localChunk),
                Optional.empty());
        when(preparedCsvChunkService.manifests()).thenReturn(List.of(manifest));

        assertThat(assignmentService.reserveNext(UUID.randomUUID(), Long.MAX_VALUE))
                .isEmpty();
    }

    @Test
    void jobCompletion_clearsCachedChunkOwnership() {
        UUID workerId = UUID.randomUUID();
        assignmentService.reserveNext(workerId, Long.MAX_VALUE);
        assignmentService.acknowledge(workerId, chunk.id());

        assignmentService.onJobCompleted(
                new JobCompletedEvent(UUID.randomUUID()));

        assertThat(assignmentService.isCachedBy(workerId, chunk.id()))
                .isFalse();
    }

    @Test
    void invalidateFile_clearsOnlyThatFilesAssignments() {
        UUID workerId = UUID.randomUUID();
        assignmentService.reserveNext(workerId, Long.MAX_VALUE);
        assignmentService.acknowledge(workerId, chunk.id());

        assignmentService.invalidateFile(chunk.id().fileId());

        assertThat(assignmentService.isCachedBy(workerId, chunk.id())).isFalse();
    }

    private PreparedCsvChunk preparedChunk(int chunkIndex,
                                           long startByte,
                                           long endByte) {
        StagingChunkId chunkId = new StagingChunkId(
                chunk.id().fileId(),
                chunk.id().generationId(),
                chunkIndex);
        PreparedCsvChunk preparedChunk = new PreparedCsvChunk(
                chunkId,
                new ChunkBoundary(startByte, endByte),
                Path.of("chunk-" + chunkIndex + ".csv"),
                endByte - startByte);
        when(preparedCsvChunkService.readyChunk(chunkId))
                .thenReturn(Optional.of(preparedChunk));
        return preparedChunk;
    }

    private void configureManifest(List<PreparedCsvChunk> chunks,
                                   int sourceOwnedChunks) {
        PreparedCsvChunkManifest manifest = new PreparedCsvChunkManifest(
                chunk.id().fileId(),
                chunk.id().generationId(),
                Path.of("source.csv"),
                chunks.stream()
                        .mapToLong(preparedChunk -> preparedChunk.boundary().endByte())
                        .max()
                        .orElse(0),
                1,
                PreparedCsvPreparationStatus.PREPARING,
                Optional.of(new ChunkBoundary(0, 1)),
                chunks.size(),
                sourceOwnedChunks,
                chunks,
                Optional.empty());
        when(preparedCsvChunkService.manifests()).thenReturn(List.of(manifest));
    }
}

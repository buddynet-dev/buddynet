package com.amazon.aws.trayapp.source.chunking.preparation;

import com.amazon.aws.trayapp.config.BenchmarkProperties;
import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import com.amazon.aws.trayapp.source.chunking.boundary.CsvChunkerService;
import com.amazon.aws.trayapp.source.chunking.staging.StagingAssignmentService;
import com.amazon.aws.trayapp.source.file.local.RegisteredLocalFile;
import com.amazon.aws.trayapp.source.job.JobCompletedEvent;
import com.amazon.aws.trayapp.source.schema.ColumnDefinition;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import com.amazon.aws.trayapp.source.chunking.staging.StagingChunkId;
import com.amazon.aws.trayapp.utils.io.CsvChunkStreamWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.util.unit.DataSize;

import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@ExtendWith(OutputCaptureExtension.class)
class PreparedCsvChunkServiceTest {

    private static final long ONE_MB = 1024L * 1024L;

    @TempDir
    Path tempDir;

    @Test
    void prepareAsync_materializesOrderedChunksWithConfiguredWorkers(
            CapturedOutput output) throws Exception {
        Path csv = createCsvLargerThan(5 * ONE_MB);
        PrechunkProperties properties = new PrechunkProperties();
        properties.setCopyWorkers(2);
        properties.setLocalShare(0.7);
        BenchmarkProperties benchmarkProperties = new BenchmarkProperties();
        benchmarkProperties.setEnabled(true);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                properties,
                benchmarkProperties,
                DataSize.ofMegabytes(2),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() ->
                            assertThat(service.completed(file.fileId())).isPresent());

            PreparedCsvChunkSet retained =
                    service.completed(file.fileId()).orElseThrow();
            assertThat(retained.chunks()).isNotEmpty();
            assertThat(retained.chunks())
                    .extracting(PreparedCsvChunk::boundary)
                    .isSortedAccordingTo(Comparator.comparingLong(ChunkBoundary::startByte));
            assertThat(retained.chunks())
                    .allSatisfy(chunk -> assertThat(chunk.chunkFile()).exists());
            assertThat(retained.chunks())
                    .extracting(chunk -> chunk.id().chunkIndex())
                    .containsExactly(0, 1);
            PreparedCsvChunkManifest manifest =
                    service.manifest(file.fileId()).orElseThrow();
            assertThat(manifest.sourceOwnedChunks()).isEqualTo(1);
            assertThat(retained.chunks())
                    .filteredOn(manifest::isRemoteEligible)
                    .extracting(chunk -> chunk.id().chunkIndex())
                    .containsExactly(0);
            assertThat(retained.chunks())
                    .filteredOn(manifest::isSourceOwned)
                    .extracting(chunk -> chunk.id().chunkIndex())
                    .containsExactly(1);
            long payloadBytes = Files.size(csv)
                    - retained.headerBoundary().endByte();
            PreparedCsvChunk sourceChunk = retained.chunks().getLast();
            long sourceBytes = sourceChunk.boundary().endByte()
                    - sourceChunk.boundary().startByte();
            long requestedSourceBytes = Math.round(payloadBytes * 0.7);
            assertThat(Math.abs(sourceBytes - requestedSourceBytes))
                    .isLessThanOrEqualTo(2 * ONE_MB);
            assertThat(retained.chunks())
                    .allSatisfy(chunk -> {
                        assertThat(chunk.id().fileId()).isEqualTo(file.fileId());
                        assertThat(chunk.id().generationId()).isEqualTo(retained.generationId());
                        assertThat(chunk.sizeBytes()).isEqualTo(chunk.chunkFile().toFile().length());
                        assertThat(chunk.chunkFile().getFileName().toString()).endsWith(".csv");
                    });

            String source = Files.readString(csv);
            String header = source.substring(0, source.indexOf('\n') + 1);
            StringBuilder copiedPayload = new StringBuilder();
            for (PreparedCsvChunk chunk : retained.chunks()) {
                String chunkContents = Files.readString(chunk.chunkFile());
                assertThat(chunkContents).startsWith(header);
                copiedPayload.append(chunkContents.substring(header.length()));
            }
            assertThat(copiedPayload).hasToString(source.substring(header.length()));
            assertThat(output)
                    .contains("[benchmark] prechunk file=benchmark.csv")
                    .contains("remoteChunkSize=2MB")
                    .contains("localShare=0.7")
                    .contains("localBytes=")
                    .contains("remoteBytes=")
                    .contains("copyWorkers=2")
                    .contains("tempFileCreate=")
                    .doesNotContain("prechunk comparison");
        } finally {
            service.destroy();
        }
    }

    @Test
    void manifest_publishesCompletedChunksBeforeWholeGenerationFinishes() throws Exception {
        Path csv = createCsvLargerThan(2 * ONE_MB);
        CountDownLatch secondCopyStarted = new CountDownLatch(1);
        CountDownLatch continueSecondCopy = new CountDownLatch(1);
        AtomicInteger copyNumber = new AtomicInteger();
        CsvChunkStreamWriter controlledWriter = new CsvChunkStreamWriter() {
            @Override
            public void writeCancellable(
                    Path sourceFile,
                    ChunkBoundary headerBoundary,
                    ChunkBoundary chunkBoundary,
                    WritableByteChannel channel,
                    BooleanSupplier cancellationRequested) {
                if (copyNumber.incrementAndGet() == 2) {
                    secondCopyStarted.countDown();
                    try {
                        if (!continueSecondCopy.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Timed out waiting to continue copy");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new UncheckedIOException(new InterruptedIOException());
                    }
                }
                super.writeCancellable(
                        sourceFile,
                        headerBoundary,
                        chunkBoundary,
                        channel,
                        cancellationRequested);
            }
        };
        PrechunkProperties properties = new PrechunkProperties();
        properties.setCopyWorkers(1);
        properties.setLocalShare(0.0);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                controlledWriter,
                properties,
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);
            assertThat(secondCopyStarted.await(5, TimeUnit.SECONDS)).isTrue();

            PreparedCsvChunkManifest inProgress = service.manifest(file.fileId()).orElseThrow();
            assertThat(inProgress.status()).isEqualTo(PreparedCsvPreparationStatus.PREPARING);
            assertThat(inProgress.totalChunks()).isGreaterThan(1);
            assertThat(inProgress.readyChunks()).hasSize(1);
            assertThat(inProgress.readyChunks().getFirst().id().chunkIndex()).isZero();
            assertThat(inProgress.readyChunks().getFirst().chunkFile()).exists();
            assertThat(inProgress.readyChunks().getFirst().chunkFile().toString())
                    .doesNotEndWith(".part");
            assertThat(service.hasWorkerVisibleWork()).isTrue();

            continueSecondCopy.countDown();
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(service.completed(file.fileId())).isPresent());

            PreparedCsvChunkManifest complete = service.manifest(file.fileId()).orElseThrow();
            assertThat(complete.generationId()).isEqualTo(inProgress.generationId());
            assertThat(complete.status()).isEqualTo(PreparedCsvPreparationStatus.COMPLETED);
            assertThat(complete.readyChunks()).hasSize(complete.totalChunks());
            assertThat(service.manifests()).containsExactly(complete);
            assertThat(service.hasWorkerVisibleWork()).isTrue();

            PreparedCsvChunk firstChunk = complete.readyChunks().getFirst();
            assertThat(service.readyChunk(firstChunk.id())).contains(firstChunk);
            assertThat(service.readyChunk(new StagingChunkId(
                    file.fileId(),
                    UUID.randomUUID(),
                    firstChunk.id().chunkIndex()))).isEmpty();
        } finally {
            continueSecondCopy.countDown();
            service.destroy();
        }
    }

    @Test
    void discard_deletesCompletedPreparedFiles() throws Exception {
        Path csv = createCsvLargerThan(ONE_MB);
        PrechunkProperties properties = new PrechunkProperties();
        properties.setLocalShare(0.0);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                properties,
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() ->
                            assertThat(service.completed(file.fileId())).isPresent());
            List<Path> preparedFiles = service.completed(file.fileId())
                    .orElseThrow()
                    .chunks()
                    .stream()
                    .map(PreparedCsvChunk::chunkFile)
                    .toList();

            service.discard(file.fileId());

            assertThat(service.completed(file.fileId())).isEmpty();
            assertThat(preparedFiles).allSatisfy(path -> assertThat(path).doesNotExist());
        } finally {
            service.destroy();
        }
    }

    @Test
    void terminalJobEvent_clearsPreparationAndWorkerOwnership()
            throws Exception {
        Path csv = createCsvLargerThan(ONE_MB);
        PrechunkProperties properties = new PrechunkProperties();
        properties.setLocalShare(0.0);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                properties,
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        StagingAssignmentService assignmentService =
                new StagingAssignmentService(
                        service,
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(5));
        RegisteredLocalFile file = registeredFile(csv);

        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext()) {
            context.registerBean(
                    "preparedCsvChunkService",
                    PreparedCsvChunkService.class,
                    () -> service);
            context.registerBean(
                    "stagingAssignmentService",
                    StagingAssignmentService.class,
                    () -> assignmentService);
            context.refresh();

            service.prepareAsync(file);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() ->
                            assertThat(service.completed(file.fileId())).isPresent());
            PreparedCsvChunkManifest manifest =
                    service.manifest(file.fileId()).orElseThrow();
            PreparedCsvChunk chunk = manifest.readyChunks()
                    .stream()
                    .filter(manifest::isRemoteEligible)
                    .findFirst()
                    .orElseThrow();
            UUID workerId = UUID.randomUUID();
            assertThat(assignmentService.reserveNext(workerId, Long.MAX_VALUE))
                    .contains(chunk);
            assertThat(assignmentService.acknowledge(workerId, chunk.id()))
                    .isTrue();
            assertThat(service.hasWorkerVisibleWork()).isTrue();

            context.publishEvent(new JobCompletedEvent(UUID.randomUUID()));

            assertThat(service.hasWorkerVisibleWork()).isFalse();
            assertThat(service.completed(file.fileId())).isEmpty();
            assertThat(chunk.chunkFile()).doesNotExist();
            assertThat(assignmentService.isCachedBy(workerId, chunk.id()))
                    .isFalse();
        }
    }

    @Test
    void plan_whenSourceFileChanged_discardsPreparedChunks() throws Exception {
        Path csv = createCsvLargerThan(ONE_MB);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                new PrechunkProperties(),
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() ->
                            assertThat(service.completed(file.fileId())).isPresent());
            List<Path> preparedFiles = service.completed(file.fileId())
                    .orElseThrow()
                    .chunks()
                    .stream()
                    .map(PreparedCsvChunk::chunkFile)
                    .toList();
            Files.writeString(csv, "id,value\n1,changed\n");

            assertThatThrownBy(() -> service.plan(file.fileId()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("changed after it was registered");

            assertThat(service.manifest(file.fileId())).isEmpty();
            assertThat(preparedFiles)
                    .allSatisfy(path -> assertThat(path).doesNotExist());
        } finally {
            service.destroy();
        }
    }

    @Test
    void failedPreparation_keepsPublishedChunksUntilDiscard() throws Exception {
        Path csv = createCsvLargerThan(2 * ONE_MB);
        AtomicInteger writes = new AtomicInteger();
        CsvChunkStreamWriter failingWriter = new CsvChunkStreamWriter() {
            @Override
            public void writeCancellable(
                    Path sourceFile,
                    ChunkBoundary headerBoundary,
                    ChunkBoundary chunkBoundary,
                    WritableByteChannel channel,
                    BooleanSupplier cancellationRequested) {
                if (writes.incrementAndGet() == 2) {
                    throw new IllegalStateException("copy failed");
                }
                super.writeCancellable(
                        sourceFile,
                        headerBoundary,
                        chunkBoundary,
                        channel,
                        cancellationRequested);
            }
        };
        PrechunkProperties properties = new PrechunkProperties();
        properties.setCopyWorkers(1);
        properties.setLocalShare(0.0);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                failingWriter,
                properties,
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(
                            service.manifest(file.fileId()).orElseThrow().status())
                            .isEqualTo(PreparedCsvPreparationStatus.FAILED));
            PreparedCsvChunk published = service.manifest(file.fileId())
                    .orElseThrow()
                    .readyChunks()
                    .getFirst();

            assertThat(published.chunkFile()).exists();
            assertThat(service.plan(file.fileId())).isPresent();

            service.discard(file.fileId());

            assertThat(published.chunkFile()).doesNotExist();
        } finally {
            service.destroy();
        }
    }

    @Test
    void discard_cancelsInProgressPreparationWithoutPublishingAnEmptyResult(
            CapturedOutput output) throws Exception {
        Path csv = createCsvLargerThan(ONE_MB);
        CountDownLatch copyStarted = new CountDownLatch(1);
        CsvChunkStreamWriter blockingWriter = new CsvChunkStreamWriter() {
            @Override
            public void writeCancellable(
                    Path sourceFile,
                    ChunkBoundary headerBoundary,
                    ChunkBoundary chunkBoundary,
                    WritableByteChannel channel,
                    BooleanSupplier cancellationRequested) {
                copyStarted.countDown();
                while (!cancellationRequested.getAsBoolean()) {
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new UncheckedIOException(new InterruptedIOException());
                    }
                }
                throw new UncheckedIOException(new InterruptedIOException());
            }
        };
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                blockingWriter,
                new PrechunkProperties(),
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);
            assertThat(copyStarted.await(5, TimeUnit.SECONDS)).isTrue();

            service.discard(file.fileId());

            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(output)
                            .contains("cancelled preparation for benchmark.csv")
                            .doesNotContain("failed for benchmark.csv"));
            assertThat(service.completed(file.fileId())).isEmpty();
        } finally {
            service.destroy();
        }
    }

    @Test
    void copyWorkers_mustBePositive() {
        PrechunkProperties properties = new PrechunkProperties();

        assertThatThrownBy(() -> properties.setCopyWorkers(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("source.prechunk.copy-workers must be at least 1");
    }

    @Test
    void localShare_mustBeRatio() {
        PrechunkProperties properties = new PrechunkProperties();

        assertThatThrownBy(() -> properties.setLocalShare(1.1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("source.prechunk.local-share must be between 0.0 and 1.0");
    }

    @Test
    void localShareZero_keepsEveryChunkRemoteEligible() throws Exception {
        Path csv = createCsvLargerThan(3 * ONE_MB);
        PrechunkProperties properties = new PrechunkProperties();
        properties.setLocalShare(0.0);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                properties,
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() ->
                            assertThat(service.completed(file.fileId())).isPresent());

            PreparedCsvChunkManifest manifest =
                    service.manifest(file.fileId()).orElseThrow();
            assertThat(manifest.sourceOwnedChunks()).isZero();
            assertThat(manifest.readyChunks())
                    .allMatch(manifest::isRemoteEligible);
            assertThat(manifest.readyChunks()).hasSizeGreaterThan(1);
        } finally {
            service.destroy();
        }
    }

    @Test
    void localShareOne_createsOneSourceChunkAndNoWorkerVisibleWork()
            throws Exception {
        Path csv = createCsvLargerThan(3 * ONE_MB);
        PrechunkProperties properties = new PrechunkProperties();
        properties.setLocalShare(1.0);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                properties,
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1),
                true);
        RegisteredLocalFile file = registeredFile(csv);

        try {
            service.prepareAsync(file);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() ->
                            assertThat(service.completed(file.fileId())).isPresent());

            PreparedCsvChunkSet set = service.completed(file.fileId()).orElseThrow();
            PreparedCsvChunkManifest manifest =
                    service.manifest(file.fileId()).orElseThrow();
            assertThat(set.chunks()).hasSize(1);
            assertThat(manifest.sourceOwnedChunks()).isEqualTo(1);
            assertThat(manifest.isSourceOwned(set.chunks().getFirst())).isTrue();
            assertThat(set.chunks().getFirst().boundary())
                    .isEqualTo(new ChunkBoundary(
                            set.headerBoundary().endByte(),
                            Files.size(csv)));
            assertThat(service.hasWorkerVisibleWork()).isFalse();
        } finally {
            service.destroy();
        }
    }

    private Path createCsvLargerThan(long minimumBytes) throws Exception {
        Path csv = tempDir.resolve("benchmark.csv");
        String row = "1,abcdefghijklmnopqrstuvwxyz0123456789\n";
        StringBuilder content = new StringBuilder((int) minimumBytes + row.length());
        content.append("id,value\n");
        while (content.length() < minimumBytes) {
            content.append(row);
        }
        Files.writeString(csv, content);
        return csv;
    }

    private RegisteredLocalFile registeredFile(Path csv) throws Exception {
        return new RegisteredLocalFile(
                UUID.randomUUID(),
                csv,
                csv.getFileName().toString(),
                Files.size(csv),
                Files.getLastModifiedTime(csv).toMillis(),
                new CsvSchema(List.of(
                        new ColumnDefinition("id", "INTEGER"),
                        new ColumnDefinition("value", "VARCHAR"))));
    }
}

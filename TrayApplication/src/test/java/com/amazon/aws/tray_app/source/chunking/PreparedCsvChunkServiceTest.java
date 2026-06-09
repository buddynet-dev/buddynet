package com.amazon.aws.tray_app.source.chunking;

import com.amazon.aws.tray_app.config.BenchmarkProperties;
import com.amazon.aws.tray_app.source.file.local.RegisteredLocalFile;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.utils.io.CsvChunkStreamWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
        BenchmarkProperties benchmarkProperties = new BenchmarkProperties();
        benchmarkProperties.setEnabled(true);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                properties,
                benchmarkProperties,
                DataSize.ofMegabytes(2));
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
                    .contains("chunkSize=2MB")
                    .contains("copyWorkers=2")
                    .contains("tempFileCreate=")
                    .doesNotContain("prechunk comparison");
        } finally {
            service.destroy();
        }
    }

    @Test
    void discard_deletesCompletedPreparedFiles() throws Exception {
        Path csv = createCsvLargerThan(ONE_MB);
        PreparedCsvChunkService service = new PreparedCsvChunkService(
                new CsvChunkerService(),
                new CsvChunkStreamWriter(),
                new PrechunkProperties(),
                new BenchmarkProperties(),
                DataSize.ofMegabytes(1));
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
                DataSize.ofMegabytes(1));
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
                new CsvSchema(List.of(
                        new ColumnDefinition("id", "INTEGER"),
                        new ColumnDefinition("value", "VARCHAR"))));
    }
}

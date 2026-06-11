package com.amazon.aws.tray_app.utils.io;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.BooleanSupplier;

/**
 * Streams a task's CSV payload by writing the shared header followed by the
 * assigned byte range from the source file.
 */
@Service
public class CsvChunkStreamWriter {

    private static final int STREAM_BUFFER_BYTES = 1024 * 1024;
    private static final BooleanSupplier NEVER_CANCEL = () -> false;

    public void write(Path sourceFile,
                      ChunkBoundary headerBoundary,
                      ChunkBoundary chunkBoundary,
                      OutputStream output) {
        writeChunk(
                sourceFile,
                headerBoundary,
                chunkBoundary,
                Channels.newChannel(output),
                NEVER_CANCEL);
    }

    /**
     * Streams a previously materialized CSV chunk using the same direct buffer
     * as source-range copying.
     */
    public void writePrepared(Path preparedChunkFile, OutputStream output) {
        if (!Files.isReadable(preparedChunkFile)) {
            throw new IllegalStateException(
                    "Prepared CSV chunk is not readable: " + preparedChunkFile);
        }

        try (FileChannel channel =
                     FileChannel.open(preparedChunkFile, StandardOpenOption.READ)) {
            FileRangeCopier.copyRange(
                    channel,
                    Channels.newChannel(output),
                    0,
                    channel.size(),
                    ByteBuffer.allocateDirect(STREAM_BUFFER_BYTES),
                    NEVER_CANCEL);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to stream prepared CSV chunk", e);
        }
    }

    /**
     * Writes a CSV chunk directly to a byte channel and returns the time spent
     * copying the header and payload ranges.
     */
    public CsvChunkWriteStats writeMeasured(Path sourceFile,
                                            ChunkBoundary headerBoundary,
                                            ChunkBoundary chunkBoundary,
                                            WritableByteChannel output) {
        return writeChunk(
                sourceFile,
                headerBoundary,
                chunkBoundary,
                output,
                NEVER_CANCEL);
    }

    /**
     * Writes a CSV chunk while allowing asynchronous preparation to stop
     * between buffer reads.
     */
    public void writeCancellable(
            Path sourceFile,
            ChunkBoundary headerBoundary,
            ChunkBoundary chunkBoundary,
            WritableByteChannel output,
            BooleanSupplier cancellationRequested) {
        writeChunk(
                sourceFile,
                headerBoundary,
                chunkBoundary,
                output,
                cancellationRequested);
    }

    private CsvChunkWriteStats writeChunk(Path sourceFile,
                                          ChunkBoundary headerBoundary,
                                          ChunkBoundary chunkBoundary,
                                          WritableByteChannel output,
                                          BooleanSupplier cancellationRequested) {
        if (!Files.isReadable(sourceFile)) {
            throw new IllegalStateException("Source CSV file is not readable: " + sourceFile);
        }

        try {
            try (FileChannel channel = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
                ByteBuffer buffer = ByteBuffer.allocateDirect(STREAM_BUFFER_BYTES);

                long headerStart = System.nanoTime();
                FileRangeCopier.copyRange(
                        channel,
                        output,
                        headerBoundary.startByte(),
                        headerBoundary.endByte(),
                        buffer,
                        cancellationRequested);
                long headerCopyNanos = System.nanoTime() - headerStart;

                long payloadStart = System.nanoTime();
                FileRangeCopier.copyRange(
                        channel,
                        output,
                        chunkBoundary.startByte(),
                        chunkBoundary.endByte(),
                        buffer,
                        cancellationRequested);
                long payloadCopyNanos = System.nanoTime() - payloadStart;
                return new CsvChunkWriteStats(headerCopyNanos, payloadCopyNanos);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to stream CSV chunk", e);
        }
    }
}

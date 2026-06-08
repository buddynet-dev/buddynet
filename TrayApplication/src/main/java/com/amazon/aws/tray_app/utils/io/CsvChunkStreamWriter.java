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

/**
 * Streams a task's CSV payload by writing the shared header followed by the
 * assigned byte range from the source file.
 */
@Service
public class CsvChunkStreamWriter {

    private static final int STREAM_BUFFER_BYTES = 1024 * 1024;

    public void write(Path sourceFile,
                      ChunkBoundary headerBoundary,
                      ChunkBoundary chunkBoundary,
                      OutputStream output) {
        writeMeasured(sourceFile, headerBoundary, chunkBoundary, output);
    }

    /**
     * Writes the shared CSV header followed by one task payload and returns the
     * time spent copying each range.
     *
     * <p>The caller owns the supplied output stream. This method flushes neither
     * compression trailers nor the stream itself because HTTP and file callers
     * have different completion requirements.</p>
     */
    public CsvChunkWriteStats writeMeasured(Path sourceFile,
                                            ChunkBoundary headerBoundary,
                                            ChunkBoundary chunkBoundary,
                                            OutputStream output) {
        return writeMeasured(
                sourceFile,
                headerBoundary,
                chunkBoundary,
                Channels.newChannel(output));
    }

    /**
     * Writes a CSV chunk directly to a byte channel. File callers should use
     * this overload to preserve direct-buffer to file-channel writes.
     */
    public CsvChunkWriteStats writeMeasured(Path sourceFile,
                                            ChunkBoundary headerBoundary,
                                            ChunkBoundary chunkBoundary,
                                            WritableByteChannel output) {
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
                        buffer);
                long headerCopyNanos = System.nanoTime() - headerStart;

                long payloadStart = System.nanoTime();
                FileRangeCopier.copyRange(
                        channel,
                        output,
                        chunkBoundary.startByte(),
                        chunkBoundary.endByte(),
                        buffer);
                long payloadCopyNanos = System.nanoTime() - payloadStart;
                return new CsvChunkWriteStats(headerCopyNanos, payloadCopyNanos);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to stream CSV chunk", e);
        }
    }
}

package com.amazon.aws.tray_app.source.task.io;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.utils.io.FileRangeCopier;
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
        if (!Files.isReadable(sourceFile)) {
            throw new IllegalStateException("Source CSV file is not readable: " + sourceFile);
        }

        try {
            try (FileChannel channel = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
                WritableByteChannel outputChannel = Channels.newChannel(output);
                ByteBuffer buffer = ByteBuffer.allocateDirect(STREAM_BUFFER_BYTES);
                FileRangeCopier.copyRange(
                        channel,
                        outputChannel,
                        headerBoundary.startByte(),
                        headerBoundary.endByte(),
                        buffer);
                FileRangeCopier.copyRange(
                        channel,
                        outputChannel,
                        chunkBoundary.startByte(),
                        chunkBoundary.endByte(),
                        buffer);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to stream CSV chunk", e);
        }
    }
}

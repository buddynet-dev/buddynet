package com.amazon.aws.tray_app.source.task.io;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import org.springframework.stereotype.Service;

import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Streams a task's CSV payload by writing the shared header followed by the
 * assigned byte range from the source file.
 */
@Service
public class CsvChunkStreamWriter {

    public void write(Path sourceFile,
                      ChunkBoundary headerBoundary,
                      ChunkBoundary chunkBoundary,
                      OutputStream output) {
        if (!Files.isReadable(sourceFile)) {
            throw new IllegalStateException("Source CSV file is not readable: " + sourceFile);
        }

        try {
            try (FileChannel channel = FileChannel.open(sourceFile, StandardOpenOption.READ)) {
                copyRange(channel, output, headerBoundary);
                copyRange(channel, output, chunkBoundary);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to stream CSV chunk", e);
        }
    }

    private void copyRange(FileChannel channel,
                           OutputStream output,
                           ChunkBoundary boundary) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(8192);
        channel.position(boundary.startByte());
        long remaining = boundary.endByte() - boundary.startByte();

        while (remaining > 0) {
            buffer.clear();
            buffer.limit((int) Math.min(buffer.capacity(), remaining));

            int read = channel.read(buffer);
            if (read == -1) {
                throw new EOFException("Source CSV ended before chunk boundary could be read");
            }

            output.write(buffer.array(), 0, read);
            remaining -= read;
        }
    }
}

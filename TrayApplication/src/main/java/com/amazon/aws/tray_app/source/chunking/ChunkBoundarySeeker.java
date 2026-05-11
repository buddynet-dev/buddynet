package com.amazon.aws.tray_app.source.chunking;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

@Component
public class ChunkBoundarySeeker {

    public ChunkingResult computeBoundaries(Path filePath, long chunkSizeBytes) {
        // Step 1: Validate inputs
        validateInputs(filePath, chunkSizeBytes);

        try {
            // Step 2: Open FileChannel
            try (FileChannel channel = FileChannel.open(filePath, StandardOpenOption.READ)) {
                long fileSize = channel.size();

                if (fileSize == 0) {
                    throw new IllegalArgumentException("File contains no data: " + filePath);
                }

                // Step 3: Find header boundary
                long headerEnd = findHeaderEnd(channel);
                ChunkBoundary headerBoundary = new ChunkBoundary(0, headerEnd);
                long cursor = headerEnd;

                // Step 4: Handle header-only file
                if (cursor >= fileSize) {
                    return new ChunkingResult(headerBoundary, List.of());
                }

                // Step 5: Chunk loop
                List<ChunkBoundary> chunks = new ArrayList<>();
                while (cursor < fileSize) {
                    long targetOffset = cursor + chunkSizeBytes;

                    if (targetOffset >= fileSize) {
                        chunks.add(new ChunkBoundary(cursor, fileSize));
                        break;
                    }

                    long chunkEnd = findNextNewline(channel, targetOffset, fileSize);
                    
                    // Ensure progress: if chunkEnd <= cursor, advance to at least cursor + 1
                    if (chunkEnd <= cursor) {
                        chunkEnd = Math.min(cursor + 1, fileSize);
                    }
                    
                    chunks.add(new ChunkBoundary(cursor, chunkEnd));
                    cursor = chunkEnd;
                }

                // Step 6: Return result
                return new ChunkingResult(headerBoundary, chunks);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void validateInputs(Path filePath, long chunkSizeBytes) {
        if (!Files.exists(filePath) || !Files.isReadable(filePath)) {
            throw new IllegalArgumentException("File not found or not readable: " + filePath);
        }

        if (chunkSizeBytes <= 0) {
            throw new IllegalArgumentException("chunkSizeBytes must be positive, got: " + chunkSizeBytes);
        }
    }

    private long findHeaderEnd(FileChannel channel) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(1);
        long position = 0;

        while (true) {
            buffer.clear();
            channel.position(position);
            int bytesRead = channel.read(buffer);

            if (bytesRead == -1) {
                throw new IllegalArgumentException("No newline found in file (invalid CSV header)");
            }

            buffer.flip();
            byte b = buffer.get();

            if (b == '\n') {
                return position + 1;
            }

            position++;
        }
    }

    private long findNextNewline(FileChannel channel, long startPosition, long fileSize) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(1024);
        long scanPosition = startPosition;

        while (scanPosition < fileSize) {
            buffer.clear();
            channel.position(scanPosition);
            int bytesRead = channel.read(buffer);

            if (bytesRead == -1) {
                return fileSize;
            }

            buffer.flip();
            for (int i = 0; i < bytesRead; i++) {
                if (buffer.get(i) == '\n') {
                    return scanPosition + i + 1;
                }
            }

            scanPosition += bytesRead;
        }

        return fileSize;
    }
}

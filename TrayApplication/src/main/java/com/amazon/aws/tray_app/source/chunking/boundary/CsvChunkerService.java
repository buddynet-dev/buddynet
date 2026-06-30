package com.amazon.aws.tray_app.source.chunking.boundary;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits a CSV file into byte ranges that can be processed independently while
 * preserving the shared header row for every task.
 */
@Service
public class CsvChunkerService {

    private static final int SCAN_BUFFER_SIZE = 1024;

    public ChunkingResult computeBoundaries(Path filePath, long chunkSizeBytes) {
        if (!Files.exists(filePath) || !Files.isReadable(filePath)) {
            throw new IllegalArgumentException("File not found or not readable: " + filePath);
        }
        if (chunkSizeBytes <= 0) {
            throw new IllegalArgumentException("chunkSizeBytes must be positive, got: " + chunkSizeBytes);
        }

        try {
            try (FileChannel channel = FileChannel.open(filePath, StandardOpenOption.READ)) {
                long fileSize = channel.size();
                if (fileSize == 0) throw new IllegalArgumentException("File contains no data: " + filePath);

                long headerEnd = findHeaderEnd(channel);
                ChunkBoundary headerBoundary = new ChunkBoundary(0, headerEnd);
                long cursor = headerEnd;

                if (cursor >= fileSize) return new ChunkingResult(headerBoundary, List.of());

                List<ChunkBoundary> chunks = new ArrayList<>();
                while (cursor < fileSize) {
                    long targetOffset = cursor + chunkSizeBytes;
                    if (targetOffset >= fileSize) {
                        chunks.add(new ChunkBoundary(cursor, fileSize));
                        break;
                    }
                    long chunkEnd = findNextNewline(channel, targetOffset, fileSize);
                    if (chunkEnd <= cursor) chunkEnd = Math.min(cursor + 1, fileSize);
                    chunks.add(new ChunkBoundary(cursor, chunkEnd));
                    cursor = chunkEnd;
                }
                return new ChunkingResult(headerBoundary, chunks);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Finds the byte just after the first newline so chunks can reuse the CSV header.
     */
    private long findHeaderEnd(FileChannel channel) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(SCAN_BUFFER_SIZE);
        long position = 0;
        long fileSize = channel.size();

        while (position < fileSize) {
            buffer.clear();
            channel.position(position);
            int bytesRead = channel.read(buffer);
            if (bytesRead == -1) {
                break;
            }

            buffer.flip();
            for (int i = 0; i < bytesRead; i++) {
                if (buffer.get(i) == '\n') {
                    return position + i + 1;
                }
            }
            position += bytesRead;
        }

        throw new IllegalArgumentException("CSV header line is missing");
    }

    private long findNextNewline(FileChannel channel, long startPosition, long fileSize) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(SCAN_BUFFER_SIZE);
        long scanPosition = startPosition;
        boolean inQuote = false;
        while (scanPosition < fileSize) {
            buffer.clear();
            channel.position(scanPosition);
            int bytesRead = channel.read(buffer);
            if (bytesRead == -1) return fileSize;
            buffer.flip();
            for (int i = 0; i < bytesRead; i++) {
                byte b = buffer.get(i);
                if (b == '"') {
                    inQuote = !inQuote;
                } else if (b == '\n' && !inQuote) {
                    return scanPosition + i + 1;
                }
            }
            scanPosition += bytesRead;
        }
        return fileSize;
    }
}

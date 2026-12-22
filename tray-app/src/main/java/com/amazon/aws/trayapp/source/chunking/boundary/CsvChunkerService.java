package com.amazon.aws.trayapp.source.chunking.boundary;

import com.amazon.aws.trayapp.source.chunking.ChunkBoundary;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits a CSV file into byte ranges that can be processed independently while
 * preserving the shared header row for every task.
 */
@Service
public class CsvChunkerService {

    private static final int SCAN_BUFFER_SIZE = 1024;
    private static final int RECORD_SCAN_BUFFER_SIZE = 1024 * 1024;

    /** Finding the boundaries reads the whole file, so they are kept for the next query on it. */
    private record Computed(Path file, long size, FileTime modified, long chunkSize, ChunkingResult result) {
        boolean matches(Path otherFile, long otherSize, FileTime otherModified, long otherChunkSize) {
            return file.equals(otherFile) && size == otherSize
                    && modified.equals(otherModified) && chunkSize == otherChunkSize;
        }
    }

    private volatile Computed latest;

    public ChunkingResult computeBoundaries(Path filePath, long chunkSizeBytes) {
        if (!Files.exists(filePath) || !Files.isReadable(filePath)) {
            throw new IllegalArgumentException("File not found or not readable: " + filePath);
        }
        if (chunkSizeBytes <= 0) {
            throw new IllegalArgumentException("chunkSizeBytes must be positive, got: " + chunkSizeBytes);
        }

        try {
            long size = Files.size(filePath);
            FileTime modified = Files.getLastModifiedTime(filePath);
            Computed previous = latest;
            if (previous != null && previous.matches(filePath, size, modified, chunkSizeBytes)) {
                return previous.result();
            }
            ChunkingResult result = scanBoundaries(filePath, chunkSizeBytes);
            latest = new Computed(filePath, size, modified, chunkSizeBytes, result);
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ChunkingResult scanBoundaries(Path filePath, long chunkSizeBytes) throws IOException {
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
                long chunkEnd = findRecordEnd(channel, cursor, targetOffset, fileSize);
                if (chunkEnd <= cursor) chunkEnd = Math.min(cursor + 1, fileSize);
                chunks.add(new ChunkBoundary(cursor, chunkEnd));
                cursor = chunkEnd;
            }
            return new ChunkingResult(headerBoundary, chunks);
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

    /**
     * Returns the end of the first record that finishes at or after {@code minEnd}.
     *
     * <p>Whether a newline sits inside a quoted field is only knowable from a record
     * start, so the scan begins there rather than at {@code minEnd}.</p>
     */
    private long findRecordEnd(FileChannel channel, long recordStart, long minEnd, long fileSize) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(RECORD_SCAN_BUFFER_SIZE);
        byte[] bytes = buffer.array();
        long scanPosition = recordStart;
        boolean inQuote = false;
        while (scanPosition < fileSize) {
            buffer.clear();
            channel.position(scanPosition);
            int bytesRead = channel.read(buffer);
            if (bytesRead == -1) return fileSize;
            buffer.flip();
            for (int i = 0; i < bytesRead; i++) {
                byte b = bytes[i];
                if (b == '"') {
                    inQuote = !inQuote;
                } else if (b == '\n' && !inQuote && scanPosition + i + 1 >= minEnd) {
                    return scanPosition + i + 1;
                }
            }
            scanPosition += bytesRead;
        }
        return fileSize;
    }
}

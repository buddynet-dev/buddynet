package com.amazon.aws.tray_app.source.service;

import com.amazon.aws.tray_app.source.model.Chunk;
import com.amazon.aws.tray_app.source.model.ChunkingResult;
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

@Service
public class ChunkingService {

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
                Chunk headerBoundary = new Chunk(0, headerEnd);
                long cursor = headerEnd;

                if (cursor >= fileSize) return new ChunkingResult(headerBoundary, List.of());

                List<Chunk> chunks = new ArrayList<>();
                while (cursor < fileSize) {
                    long targetOffset = cursor + chunkSizeBytes;
                    if (targetOffset >= fileSize) {
                        chunks.add(new Chunk(cursor, fileSize));
                        break;
                    }
                    long chunkEnd = findNextNewline(channel, targetOffset, fileSize);
                    if (chunkEnd <= cursor) chunkEnd = Math.min(cursor + 1, fileSize);
                    chunks.add(new Chunk(cursor, chunkEnd));
                    cursor = chunkEnd;
                }
                return new ChunkingResult(headerBoundary, chunks);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private long findHeaderEnd(FileChannel channel) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(1);
        long position = 0;
        while (true) {
            buffer.clear();
            channel.position(position);
            int bytesRead = channel.read(buffer);
            if (bytesRead == -1) throw new IllegalArgumentException("No newline found in file (invalid CSV header)");
            buffer.flip();
            if (buffer.get() == '\n') return position + 1;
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
            if (bytesRead == -1) return fileSize;
            buffer.flip();
            for (int i = 0; i < bytesRead; i++) {
                if (buffer.get(i) == '\n') return scanPosition + i + 1;
            }
            scanPosition += bytesRead;
        }
        return fileSize;
    }
}

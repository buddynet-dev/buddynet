package com.amazon.aws.tray_app.source.chunking;

import com.amazon.aws.tray_app.source.chunking.CsvChunkerService;
import com.amazon.aws.tray_app.source.chunking.ChunkingResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;

public class BigFileTimingTest {

    @Test
    @EnabledIfSystemProperty(named = "runBigFileTest", matches = "true")
    void timeLargeFileChunking() {
        // Configuration
        Path dataPath = Path.of("big_test.csv");
        long chunkSizeBytes = 128 * 1024 * 1024; // 128 MB

        // Create chunker
        CsvChunkerService seeker = new CsvChunkerService();

        // Start timer
        long startTime = System.nanoTime();

        // Call the chunking
        ChunkingResult result = seeker.computeBoundaries(dataPath, chunkSizeBytes);

        // Stop timer
        long endTime = System.nanoTime();
        long durationMs = (endTime - startTime) / 1_000_000;

        // Print result info
        System.out.println("=== Chunking Performance Test ===");
        System.out.println("File: " + dataPath);
        System.out.println("Chunk size: " + chunkSizeBytes + " bytes (" + (chunkSizeBytes / (1024 * 1024)) + " MB)");
        System.out.println("Number of chunks: " + result.chunks().size());
        System.out.println("Time taken: " + durationMs + " ms");
        System.out.println("Header boundary: " + result.headerBoundary());
    }
}

package com.amazon.aws.tray_app.source.chunking.boundary;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import java.util.List;

/**
 * Header range plus data chunk ranges computed for one CSV source file.
 */
public record ChunkingResult(ChunkBoundary headerBoundary, List<ChunkBoundary> chunks) {
    public ChunkingResult {
        if (headerBoundary == null) {
            throw new IllegalArgumentException("headerBoundary must not be null");
        }
        if (chunks == null) {
            throw new IllegalArgumentException("chunks must not be null");
        }
        chunks = List.copyOf(chunks);
    }
}

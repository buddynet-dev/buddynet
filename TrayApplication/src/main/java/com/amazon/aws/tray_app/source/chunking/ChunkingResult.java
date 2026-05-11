package com.amazon.aws.tray_app.source.chunking;

import java.util.List;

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

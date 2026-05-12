package com.amazon.aws.tray_app.source.chunking;

public record ChunkBoundary(long startByte, long endByte) {
    public ChunkBoundary {
        if (startByte < 0) {
            throw new IllegalArgumentException(
                "startByte must be >= 0, got: " + startByte);
        }
        if (endByte <= startByte) {
            throw new IllegalArgumentException(
                "endByte must be > startByte, got endByte=" + endByte
                + " startByte=" + startByte);
        }
    }
}

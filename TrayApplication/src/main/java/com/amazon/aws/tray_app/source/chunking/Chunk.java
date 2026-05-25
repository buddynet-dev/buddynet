package com.amazon.aws.tray_app.source.chunking;

public record Chunk(long startByte, long endByte) {
    public Chunk {
        if (startByte < 0) throw new IllegalArgumentException("startByte must be >= 0, got: " + startByte);
        if (endByte <= startByte) throw new IllegalArgumentException(
            "endByte must be > startByte, got endByte=" + endByte + " startByte=" + startByte);
    }
}

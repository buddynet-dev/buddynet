package com.amazon.aws.tray_app.source.task.dto;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;

import java.nio.file.Path;

/**
 * Source-file byte ranges that a remote worker is authorized to download for
 * an already assigned task.
 */
public record AssignedTaskChunk(
        Path sourceFile,
        ChunkBoundary headerBoundary,
        ChunkBoundary chunkBoundary,
        Path preparedChunkFile
) {
}

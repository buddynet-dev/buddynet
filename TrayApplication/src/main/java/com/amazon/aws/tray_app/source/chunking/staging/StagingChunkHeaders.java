package com.amazon.aws.tray_app.source.chunking.staging;

import org.springframework.http.HttpHeaders;

import java.util.Optional;
import java.util.UUID;

/**
 * Identifies decoded staging content independently from its wire encoding.
 */
public final class StagingChunkHeaders {

    public static final String FILE_ID = "X-Tray-Staging-File-Id";
    public static final String GENERATION_ID = "X-Tray-Staging-Generation-Id";
    public static final String CHUNK_INDEX = "X-Tray-Staging-Chunk-Index";
    public static final String SIZE_BYTES = "X-Tray-Staging-Size-Bytes";

    private StagingChunkHeaders() {
    }

    public static HttpHeaders from(StagingChunkId chunkId, long sizeBytes) {
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        HttpHeaders headers = new HttpHeaders();
        addIdentity(headers, chunkId);
        headers.add(SIZE_BYTES, Long.toString(sizeBytes));
        return headers;
    }

    public static void addIdentity(HttpHeaders headers, StagingChunkId chunkId) {
        headers.add(FILE_ID, chunkId.fileId().toString());
        headers.add(GENERATION_ID, chunkId.generationId().toString());
        headers.add(CHUNK_INDEX, Integer.toString(chunkId.chunkIndex()));
    }

    public static StagingChunkId toChunkId(HttpHeaders headers) {
        try {
            return new StagingChunkId(
                    UUID.fromString(required(headers, FILE_ID)),
                    UUID.fromString(required(headers, GENERATION_ID)),
                    Integer.parseInt(required(headers, CHUNK_INDEX)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid staging chunk identity", e);
        }
    }

    public static Optional<StagingChunkId> optionalChunkId(HttpHeaders headers) {
        if (headers.getFirst(FILE_ID) == null) {
            return Optional.empty();
        }
        return Optional.of(toChunkId(headers));
    }

    public static long sizeBytes(HttpHeaders headers) {
        try {
            long sizeBytes = Long.parseLong(required(headers, SIZE_BYTES));
            if (sizeBytes < 0) {
                throw new IllegalArgumentException("Negative staging chunk size");
            }
            return sizeBytes;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid staging chunk size", e);
        }
    }

    private static String required(HttpHeaders headers, String name) {
        String value = headers.getFirst(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing staging chunk header: " + name);
        }
        return value;
    }
}

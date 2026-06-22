package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.source.chunking.staging.StagingBundleId;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared headers for direct worker-to-source polling.
 */
public final class WorkerWorkHeaders {

    public static final String WORK_TYPE = "X-Tray-Work-Type";
    public static final String SOURCE_NODE_ID = "X-Tray-Source-Node-Id";
    public static final String CHUNK_INCLUDED = "X-Tray-Chunk-Included";
    public static final String ACCEPT_STAGING = "X-Tray-Accept-Staging";
    public static final String MAX_STAGING_CHUNK_BYTES =
            "X-Tray-Max-Staging-Chunk-Bytes";
    public static final String CACHED_CHUNK = "X-Tray-Cached-Chunk";
    public static final String EVICTED_CHUNK = "X-Tray-Evicted-Chunk";
    public static final String EVICTED_BUNDLE = "X-Tray-Evicted-Bundle";
    public static final String RESET_STAGED_CHUNKS =
            "X-Tray-Reset-Staged-Chunks";
    public static final String SOURCE_AVAILABLE =
            "X-Tray-Source-Available";
    public static final String RETRY_AFTER_MILLIS = "X-Tray-Retry-After-Millis";

    private WorkerWorkHeaders() {
    }

    public static void addResponseHeaders(HttpHeaders headers,
                                          WorkerWorkType type,
                                          UUID sourceNodeId,
                                          boolean chunkIncluded) {
        headers.add(WORK_TYPE, type.name());
        headers.add(SOURCE_NODE_ID, sourceNodeId.toString());
        headers.add(CHUNK_INCLUDED, Boolean.toString(chunkIncluded));
    }

    public static WorkerWorkType workType(HttpHeaders headers) {
        try {
            return WorkerWorkType.valueOf(required(headers, WORK_TYPE));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid worker work type", e);
        }
    }

    public static UUID sourceNodeId(HttpHeaders headers) {
        try {
            return UUID.fromString(required(headers, SOURCE_NODE_ID));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid source node id", e);
        }
    }

    public static boolean chunkIncluded(HttpHeaders headers) {
        String value = required(headers, CHUNK_INCLUDED);
        if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Invalid chunk-included flag");
        }
        return Boolean.parseBoolean(value);
    }

    public static String encodeChunkId(StagingChunkId chunkId) {
        return chunkId.fileId() + ":" + chunkId.generationId() + ":"
                + chunkId.chunkIndex();
    }

    public static String encodeBundleId(StagingBundleId bundleId) {
        return bundleId.fileId() + ":" + bundleId.generationId();
    }

    public static Optional<StagingChunkId> optionalChunkId(HttpHeaders headers,
                                                            String headerName) {
        String value = headers.getFirst(headerName);
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String[] parts = value.split(":", 3);
        if (parts.length != 3) {
            throw new IllegalArgumentException("Invalid staging chunk acknowledgement");
        }
        try {
            return Optional.of(new StagingChunkId(
                    UUID.fromString(parts[0]),
                    UUID.fromString(parts[1]),
                    Integer.parseInt(parts[2])));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid staging chunk acknowledgement", e);
        }
    }

    public static List<StagingBundleId> bundleIds(
            HttpHeaders headers,
            String headerName) {
        List<String> values = headers.get(headerName);
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .map(WorkerWorkHeaders::decodeBundleId)
                .toList();
    }

    private static StagingBundleId decodeBundleId(String value) {
        String[] parts = value.split(":", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException("Invalid staging bundle eviction");
        }
        try {
            return new StagingBundleId(
                    UUID.fromString(parts[0]),
                    UUID.fromString(parts[1]));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid staging bundle eviction", e);
        }
    }

    public static boolean acceptsStaging(HttpHeaders headers) {
        String value = headers.getFirst(ACCEPT_STAGING);
        return value == null || Boolean.parseBoolean(value);
    }

    public static boolean resetsStagedChunks(HttpHeaders headers) {
        return Boolean.parseBoolean(headers.getFirst(RESET_STAGED_CHUNKS));
    }

    public static boolean sourceAvailable(HttpHeaders headers) {
        String value = headers.getFirst(SOURCE_AVAILABLE);
        return value == null || Boolean.parseBoolean(value);
    }

    public static long maxStagingChunkBytes(HttpHeaders headers) {
        String value = headers.getFirst(MAX_STAGING_CHUNK_BYTES);
        if (value == null || value.isBlank()) {
            return Long.MAX_VALUE;
        }
        try {
            long sizeBytes = Long.parseLong(value);
            if (sizeBytes < 0) {
                throw new IllegalArgumentException(
                        "Maximum staging chunk size must not be negative");
            }
            return sizeBytes;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Invalid maximum staging chunk size",
                    e);
        }
    }

    private static String required(HttpHeaders headers, String name) {
        String value = headers.getFirst(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing worker work header: " + name);
        }
        return value;
    }
}

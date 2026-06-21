package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.source.chunking.staging.StagingBundleId;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkHeaders;
import com.amazon.aws.tray_app.source.chunking.staging.StagingChunkId;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import com.amazon.aws.tray_app.source.task.transfer.ClaimedTaskChunkHeaders;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.worker.result.QueryResultArtifact;
import com.amazon.aws.tray_app.worker.result.ResultMediaTypes;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import com.amazon.aws.tray_app.worker.staging.StagingChunkDownloader;
import com.amazon.aws.tray_app.worker.staging.WorkerStagingProperties;
import com.amazon.aws.tray_app.worker.staging.cache.StagedChunkCache;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunk;
import com.amazon.aws.tray_app.worker.staging.model.StagedChunkKey;
import com.amazon.aws.tray_app.worker.transfer.ChunkInputDecoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Polls a source for staged data or executable work and handles task reports.
 */
@Service
public class ClaimTaskService {

    private static final Logger log = LoggerFactory.getLogger(ClaimTaskService.class);
    private static final int DOWNLOAD_BUFFER_BYTES = 1024 * 1024;
    private static final String ACCEPTED_CHUNK_ENCODINGS = "zstd, lz4, gzip";
    private static final long DEFAULT_RETRY_MILLIS = 250;

    private final UUID workerId;
    private final RestClient restClient;
    private final ChunkInputDecoder chunkInputDecoder;
    private final StagingChunkDownloader stagingChunkDownloader;
    private final StagedChunkCache stagedChunkCache;
    private final Map<String, UUID> sourceNodeIds = new ConcurrentHashMap<>();
    private final Map<String, StagingChunkId> pendingAcknowledgements =
            new ConcurrentHashMap<>();
    private final Map<String, StagingChunkId> pendingChunkEvictions =
            new ConcurrentHashMap<>();
    private final Map<String, List<StagingBundleId>> pendingBundleEvictions =
            new ConcurrentHashMap<>();
    private final Set<String> pendingCacheResets =
            ConcurrentHashMap.newKeySet();

    public ClaimTaskService(NodeIdentityService nodeIdentityService,
                            ChunkInputDecoder chunkInputDecoder,
                            StagingChunkDownloader stagingChunkDownloader,
                            StagedChunkCache stagedChunkCache,
                            WorkerStagingProperties properties) {
        this.workerId = nodeIdentityService.getNodeId();
        this.chunkInputDecoder = chunkInputDecoder;
        this.stagingChunkDownloader = stagingChunkDownloader;
        this.stagedChunkCache = stagedChunkCache;
        this.restClient = buildRestClient(
                properties.getConnectTimeoutMs(),
                properties.getReadTimeoutMs());
        log.info("Worker work HTTP client initialized with pooled JDK HttpClient "
                        + "(connectTimeout={}ms, readTimeout={}ms)",
                properties.getConnectTimeoutMs(),
                properties.getReadTimeoutMs());
    }

    public RemoteWorkResult pollWork(
            String sourceUrl,
            BooleanSupplier cancellationRequested) {
        Objects.requireNonNull(cancellationRequested, "cancellationRequested");
        String normalizedSourceUrl = normalizeSourceUrl(sourceUrl);
        StagingChunkId acknowledgement = pendingAcknowledgements.get(normalizedSourceUrl);
        StagingChunkId chunkEviction =
                pendingChunkEvictions.get(normalizedSourceUrl);
        List<StagingBundleId> bundleEvictions =
                pendingBundleEvictions(normalizedSourceUrl);
        boolean resetStagedChunks = pendingCacheResets.contains(normalizedSourceUrl);
        AtomicReference<TaskAssignmentResponse> claimedTask = new AtomicReference<>();
        long requestStarted = System.nanoTime();

        try {
            var request = restClient.get()
                    .uri(normalizedSourceUrl
                            + "/jobs/tasks/claim-chunk?workerId={workerId}", workerId)
                    .header(HttpHeaders.ACCEPT_ENCODING, ACCEPTED_CHUNK_ENCODINGS)
                    .header(
                            WorkerWorkHeaders.ACCEPT_STAGING,
                            Boolean.toString(stagedChunkCache.acceptsMoreStaging()))
                    .header(
                            WorkerWorkHeaders.MAX_STAGING_CHUNK_BYTES,
                            Long.toString(stagedChunkCache.maxStagingChunkBytes()));
            if (acknowledgement != null) {
                request.header(
                        WorkerWorkHeaders.CACHED_CHUNK,
                        WorkerWorkHeaders.encodeChunkId(acknowledgement));
            }
            if (chunkEviction != null) {
                request.header(
                        WorkerWorkHeaders.EVICTED_CHUNK,
                        WorkerWorkHeaders.encodeChunkId(chunkEviction));
            }
            if (!bundleEvictions.isEmpty()) {
                request.header(
                        WorkerWorkHeaders.EVICTED_BUNDLE,
                        bundleEvictions.stream()
                                .map(WorkerWorkHeaders::encodeBundleId)
                                .toArray(String[]::new));
            }
            if (resetStagedChunks) {
                request.header(
                        WorkerWorkHeaders.RESET_STAGED_CHUNKS,
                        Boolean.TRUE.toString());
            }

            RemoteWorkResult result = request.exchange((httpRequest, response) ->
                    decodeWorkResponse(
                            normalizedSourceUrl,
                            response,
                            claimedTask,
                            cancellationRequested));
            if (acknowledgement != null) {
                pendingAcknowledgements.remove(
                        normalizedSourceUrl,
                        acknowledgement);
            }
            if (chunkEviction != null) {
                pendingChunkEvictions.remove(normalizedSourceUrl, chunkEviction);
            }
            if (!bundleEvictions.isEmpty()) {
                pendingBundleEvictions.remove(normalizedSourceUrl, bundleEvictions);
            }
            if (resetStagedChunks) {
                pendingCacheResets.remove(normalizedSourceUrl);
            }
            logStagingRequestComplete(
                    normalizedSourceUrl,
                    result,
                    requestStarted);
            return result;
        } catch (RestClientException
                 | UncheckedIOException
                 | IllegalArgumentException e) {
            TaskAssignmentResponse task = claimedTask.get();
            if (task != null) {
                releaseTaskById(normalizedSourceUrl, task.taskId());
            }
            log.warn("Failed to poll work from {} as worker {}: {}",
                    normalizedSourceUrl, shortId(workerId), e.getMessage());
            return new RemoteWorkResult.RetryAfter(DEFAULT_RETRY_MILLIS);
        }
    }

    private void logStagingRequestComplete(
            String sourceUrl,
            RemoteWorkResult result,
            long requestStarted) {
        if (!(result instanceof RemoteWorkResult.Staged stagedResult)) {
            return;
        }
        StagedChunk staged = stagedResult.chunk();
        StagingChunkId chunkId = staged.key().chunkId();
        log.info("[staging] worker request complete source={} worker={} file={} generation={} chunk={} requestToCache={}ms",
                sourceUrl,
                shortId(workerId),
                shortId(chunkId.fileId()),
                shortId(chunkId.generationId()),
                chunkId.chunkIndex(),
                (System.nanoTime() - requestStarted) / 1_000_000);
    }

    private RemoteWorkResult decodeWorkResponse(
            String sourceUrl,
            ClientHttpResponse response,
            AtomicReference<TaskAssignmentResponse> claimedTask,
            BooleanSupplier cancellationRequested) throws IOException {
        int status = response.getStatusCode().value();
        if (status == 202) {
            return new RemoteWorkResult.RetryAfter(retryDelay(response.getHeaders()));
        }
        if (status == 204) {
            return WorkerWorkHeaders.sourceAvailable(response.getHeaders())
                    ? new RemoteWorkResult.NoWork()
                    : new RemoteWorkResult.SourceUnavailable();
        }
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new RestClientException(
                    "Work request failed with status " + response.getStatusCode());
        }

        WorkerWorkType workType = WorkerWorkHeaders.workType(response.getHeaders());
        UUID sourceNodeId = WorkerWorkHeaders.sourceNodeId(response.getHeaders());
        rememberSourceIdentity(sourceUrl, sourceNodeId);

        if (workType == WorkerWorkType.STAGING) {
            StagingChunkId stagingChunkId =
                    StagingChunkHeaders.toChunkId(response.getHeaders());
            Optional<StagedChunk> staged;
            try {
                staged = stagingChunkDownloader.download(
                        sourceNodeId,
                        response,
                        cancellationRequested);
            } catch (RuntimeException e) {
                pendingChunkEvictions.putIfAbsent(sourceUrl, stagingChunkId);
                throw e;
            }
            if (staged.isEmpty()) {
                pendingChunkEvictions.putIfAbsent(sourceUrl, stagingChunkId);
                return new RemoteWorkResult.RetryAfter(DEFAULT_RETRY_MILLIS);
            }
            pendingAcknowledgements.put(
                    sourceUrl,
                    staged.get().key().chunkId());
            return new RemoteWorkResult.Staged(staged.get());
        }

        TaskAssignmentResponse task = decodeTaskAssignment(response);
        claimedTask.set(task);
        boolean chunkIncluded = WorkerWorkHeaders.chunkIncluded(response.getHeaders());
        StagedChunkKey stagedKey = task.stagingChunkId() == null
                ? null
                : new StagedChunkKey(sourceNodeId, task.stagingChunkId());
        if (!chunkIncluded) {
            StagedChunk staged = stagedChunkCache.find(stagedKey)
                    .orElseThrow(() -> {
                        pendingChunkEvictions.putIfAbsent(
                                sourceUrl,
                                task.stagingChunkId());
                        return new RestClientException(
                                "Source assigned cached task but worker no longer has the chunk");
                    });
            Path chunkFile = stagedChunkCache.materialize(stagedKey);
            return new RemoteWorkResult.Execution(new WorkerTaskAssignment(
                    task.taskId(),
                    task.jobId(),
                    task.executionPlan(),
                    chunkFile,
                    stagedKey,
                    true));
        }

        Path chunkFile = createChunkFile();
        try (InputStream input = chunkInputDecoder.decode(response, response.getBody());
             OutputStream output = Files.newOutputStream(
                     chunkFile,
                     StandardOpenOption.WRITE)) {
            copyDownloadedChunk(input, output, cancellationRequested);
            return new RemoteWorkResult.Execution(new WorkerTaskAssignment(
                    task.taskId(),
                    task.jobId(),
                    task.executionPlan(),
                    chunkFile,
                    stagedKey,
                    true));
        } catch (IOException e) {
            deleteChunkFile(chunkFile);
            throw new UncheckedIOException("Failed to write claimed task chunk", e);
        }
    }

    private List<StagingBundleId> pendingBundleEvictions(String sourceUrl) {
        List<StagingBundleId> existing = pendingBundleEvictions.get(sourceUrl);
        if (existing != null) {
            return existing;
        }
        UUID sourceNodeId = sourceNodeIds.get(sourceUrl);
        if (sourceNodeId == null) {
            return List.of();
        }
        List<StagingBundleId> evicted =
                stagedChunkCache.pollEvictedBundles(sourceNodeId);
        if (!evicted.isEmpty()) {
            pendingBundleEvictions.put(sourceUrl, evicted);
        }
        return evicted;
    }

    private void rememberSourceIdentity(String sourceUrl, UUID sourceNodeId) {
        UUID existing = sourceNodeIds.put(sourceUrl, sourceNodeId);
        if (existing != null && !existing.equals(sourceNodeId)) {
            pendingAcknowledgements.remove(sourceUrl);
            pendingChunkEvictions.remove(sourceUrl);
            pendingBundleEvictions.remove(sourceUrl);
            stagedChunkCache.invalidateSource(existing);
            log.info("Source identity at {} changed from {} to {}; discarded stale cached chunks",
                    sourceUrl,
                    shortId(existing),
                    shortId(sourceNodeId));
        }
    }

    private long retryDelay(HttpHeaders headers) {
        String value = headers.getFirst(WorkerWorkHeaders.RETRY_AFTER_MILLIS);
        if (value == null) {
            return DEFAULT_RETRY_MILLIS;
        }
        try {
            return Math.max(0, Long.parseLong(value));
        } catch (NumberFormatException e) {
            return DEFAULT_RETRY_MILLIS;
        }
    }

    private TaskAssignmentResponse decodeTaskAssignment(ClientHttpResponse response) {
        try {
            return ClaimedTaskChunkHeaders.toTaskAssignment(response.getHeaders());
        } catch (IllegalArgumentException e) {
            throw new RestClientException(
                    "Claimed chunk response has invalid task metadata",
                    e);
        }
    }

    public boolean reportTaskCompleted(
            String sourceUrl,
            WorkerTaskAssignment task,
            QueryResult result) {
        try {
            restClient.post()
                    .uri(normalizeSourceUrl(sourceUrl)
                                    + "/jobs/tasks/{taskId}/complete?workerId={workerId}",
                            task.taskId(), workerId)
                    .body(result)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (RestClientException e) {
            log.warn("Failed to report task {} complete to {}: {}",
                    shortId(task.taskId()), sourceUrl, e.getMessage());
            return false;
        }
    }

    public boolean reportTaskArtifact(
            String sourceUrl,
            WorkerTaskAssignment task,
            QueryResultArtifact artifact) {
        try {
            restClient.post()
                    .uri(normalizeSourceUrl(sourceUrl)
                                    + "/jobs/tasks/{taskId}/complete?workerId={workerId}",
                            task.taskId(), workerId)
                    .contentType(MediaType.parseMediaType(
                            ResultMediaTypes.ARROW_IPC_STREAM_VALUE))
                    .contentLength(artifact.sizeBytes())
                    .body(new FileSystemResource(artifact.path()))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (RestClientException e) {
            log.warn("Failed to report Arrow task {} complete to {}: {}",
                    shortId(task.taskId()), sourceUrl, e.getMessage());
            return false;
        }
    }

    public TaskReleaseOutcome releaseTask(
            String sourceUrl,
            WorkerTaskAssignment task) {
        return releaseTaskById(normalizeSourceUrl(sourceUrl), task.taskId());
    }

    public void invalidateSource(String sourceUrl) {
        String normalizedSourceUrl = normalizeSourceUrl(sourceUrl);
        UUID sourceNodeId = sourceNodeIds.remove(normalizedSourceUrl);
        pendingAcknowledgements.remove(normalizedSourceUrl);
        pendingChunkEvictions.remove(normalizedSourceUrl);
        pendingBundleEvictions.remove(normalizedSourceUrl);
        pendingCacheResets.add(normalizedSourceUrl);
        if (sourceNodeId != null) {
            stagedChunkCache.invalidateSource(sourceNodeId);
            log.info("Discarded staged chunks for unavailable source {} ({})",
                    normalizedSourceUrl,
                    shortId(sourceNodeId));
        }
    }

    private TaskReleaseOutcome releaseTaskById(String sourceUrl, UUID taskId) {
        try {
            restClient.post()
                    .uri(sourceUrl + "/jobs/tasks/{taskId}/release?workerId={workerId}",
                            taskId, workerId)
                    .retrieve()
                    .toBodilessEntity();
            return TaskReleaseOutcome.RELEASED;
        } catch (RestClientException e) {
            log.debug("Failed to release task {} to {}: {}",
                    shortId(taskId), sourceUrl, e.getMessage());
            return isRetryableReleaseFailure(e)
                    ? TaskReleaseOutcome.RETRYABLE_FAILURE
                    : TaskReleaseOutcome.REJECTED;
        }
    }

    private boolean isRetryableReleaseFailure(RestClientException failure) {
        if (!(failure instanceof RestClientResponseException responseFailure)) {
            return true;
        }

        int status = responseFailure.getStatusCode().value();
        return status == 408 || status == 429 || status >= 500;
    }

    private void copyDownloadedChunk(
            InputStream input,
            OutputStream output,
            BooleanSupplier cancellationRequested) throws IOException {
        byte[] buffer = new byte[DOWNLOAD_BUFFER_BYTES];
        int read;
        while (true) {
            if (cancellationRequested.getAsBoolean()
                    || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException(
                        "Claimed task chunk download cancelled");
            }
            read = input.read(buffer);
            if (read == -1) {
                return;
            }
            output.write(buffer, 0, read);
        }
    }

    private Path createChunkFile() {
        try {
            return Files.createTempFile("tray-worker-task-", ".csv");
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "Failed to create claimed task chunk file",
                    e);
        }
    }

    private void deleteChunkFile(Path chunkFile) {
        try {
            Files.deleteIfExists(chunkFile);
        } catch (IOException e) {
            log.warn("Failed to delete incomplete chunk file {}: {}",
                    chunkFile, e.getMessage());
        }
    }

    private String normalizeSourceUrl(String sourceUrl) {
        return sourceUrl.stripTrailing().replaceAll("/+$", "");
    }

    private RestClient buildRestClient(
            int connectTimeoutMs,
            int readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder().requestFactory(factory).build();
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}

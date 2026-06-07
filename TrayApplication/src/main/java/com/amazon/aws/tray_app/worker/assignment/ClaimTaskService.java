package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.source.task.web.ClaimedTaskChunkHeaders;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Claims task assignments from source nodes and downloads their CSV chunks for local execution.
 */
@Service
public class ClaimTaskService {

    private static final Logger log = LoggerFactory.getLogger(ClaimTaskService.class);
    private static final int DOWNLOAD_BUFFER_BYTES = 1024 * 1024;

    private final UUID workerId;
    private final RestClient restClient;

    public ClaimTaskService(NodeIdentityService nodeIdentityService,
                            @Value("${worker.task-claim.connect-timeout-ms:2000}") int connectTimeoutMs,
                            @Value("${worker.task-claim.read-timeout-ms:30000}") int readTimeoutMs) {
        this.workerId = nodeIdentityService.getNodeId();
        this.restClient = buildRestClient(connectTimeoutMs, readTimeoutMs);
        log.info("Worker task HTTP client initialized with pooled JDK HttpClient "
                + "(connectTimeout={}ms, readTimeout={}ms)", connectTimeoutMs, readTimeoutMs);
    }

    public Optional<WorkerTaskAssignment> claimAndDownloadChunk(String sourceUrl) {
        try {
            long downloadStart = System.nanoTime();
            WorkerTaskAssignment taskAssignment = restClient.get()
                    .uri(sourceUrl + "/jobs/tasks/claim-chunk?workerId={workerId}", workerId)
                    .exchange((request, response) -> {
                        long claimResponseNanos = System.nanoTime() - downloadStart;
                        if (response.getStatusCode().value() == 204) {
                            return null;
                        }
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw new RestClientException(
                                    "Claim and chunk download failed with status " + response.getStatusCode());
                        }

                        long metadataDecodeStart = System.nanoTime();
                        TaskAssignmentResponse task = decodeTaskAssignment(response);
                        long metadataDecodeNanos = System.nanoTime() - metadataDecodeStart;

                        long tempCreateStart = System.nanoTime();
                        Path chunkFile = createChunkFile();
                        long remoteTempCreateNanos = System.nanoTime() - tempCreateStart;

                        try (InputStream input = response.getBody();
                             OutputStream output = Files.newOutputStream(chunkFile, StandardOpenOption.WRITE)) {
                            long chunkCopyStart = System.nanoTime();
                            long downloadedBytes = copyDownloadedChunk(input, output);
                            long remoteChunkCopyNanos = System.nanoTime() - chunkCopyStart;
                            long downloadNanos = System.nanoTime() - downloadStart;
                            return new WorkerTaskAssignment(
                                    task.taskId(),
                                    task.jobId(),
                                    task.perChunkSql(),
                                    task.schema(),
                                    chunkFile,
                                    0,
                                    downloadNanos,
                                    downloadedBytes,
                                    claimResponseNanos,
                                    metadataDecodeNanos,
                                    remoteTempCreateNanos,
                                    remoteChunkCopyNanos);
                        } catch (IOException e) {
                            deleteChunkFile(chunkFile);
                            throw new UncheckedIOException("Failed to write claimed task chunk", e);
                        }
                    });
            return Optional.ofNullable(taskAssignment);
        } catch (RestClientException e) {
            log.warn("Failed to claim task from {} as worker {}: {}",
                    sourceUrl, shortId(workerId), e.getMessage());
            return Optional.empty();
        }
    }

    private TaskAssignmentResponse decodeTaskAssignment(ClientHttpResponse response) {
        try {
            return ClaimedTaskChunkHeaders.toTaskAssignment(response.getHeaders());
        } catch (IllegalArgumentException e) {
            throw new RestClientException("Claimed chunk response has invalid task metadata", e);
        }
    }

    public boolean reportTaskCompleted(String sourceUrl, WorkerTaskAssignment task, QueryResult result) {
        try {
            restClient.post()
                    .uri(sourceUrl + "/jobs/tasks/{taskId}/complete?workerId={workerId}",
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

    private long copyDownloadedChunk(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[DOWNLOAD_BUFFER_BYTES];
        long bytesCopied = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
            bytesCopied += read;
        }
        return bytesCopied;
    }

    private Path createChunkFile() {
        try {
            return Files.createTempFile("tray-worker-task-", ".csv");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create claimed task chunk file", e);
        }
    }

    private void deleteChunkFile(Path chunkFile) {
        try {
            Files.deleteIfExists(chunkFile);
        } catch (IOException e) {
            log.warn("Failed to delete incomplete chunk file {}: {}", chunkFile, e.getMessage());
        }
    }

    private RestClient buildRestClient(int connectTimeoutMs, int readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder().requestFactory(factory).build();
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

}

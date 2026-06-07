package com.amazon.aws.tray_app.worker.assignment;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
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

    public Optional<WorkerTaskAssignment> claimAndDownloadTask(String sourceUrl) {
        try {
            long pollStart = System.nanoTime();
            ResponseEntity<TaskAssignmentResponse> response = restClient.get()
                    .uri(sourceUrl + "/jobs/tasks/poll?workerId={workerId}", workerId)
                    .retrieve()
                    .toEntity(TaskAssignmentResponse.class);
            long pollNanos = System.nanoTime() - pollStart;

            TaskAssignmentResponse task = response.getBody();
            if (task == null) {
                return Optional.empty();
            }

            return Optional.of(downloadChunk(sourceUrl, task, pollNanos));
        } catch (RestClientException e) {
            log.warn("Failed to claim task from {} as worker {}: {}",
                    sourceUrl, shortId(workerId), e.getMessage());
            return Optional.empty();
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

    private WorkerTaskAssignment downloadChunk(String sourceUrl, TaskAssignmentResponse task, long pollNanos) {
        Path chunkFile = createChunkFile();

        try {
            long downloadStart = System.nanoTime();
            long downloadedBytes = restClient.get()
                    .uri(sourceUrl + "/jobs/tasks/{taskId}/chunk?workerId={workerId}",
                            task.taskId(), workerId)
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw new RestClientException(
                                    "Chunk download failed with status " + response.getStatusCode());
                        }

                        try (InputStream input = response.getBody();
                             OutputStream output = Files.newOutputStream(chunkFile, StandardOpenOption.WRITE)) {
                            return copyDownloadedChunk(input, output);
                        } catch (IOException e) {
                            throw new UncheckedIOException("Failed to write claimed task chunk", e);
                        }
                    });
            long downloadNanos = System.nanoTime() - downloadStart;

            return new WorkerTaskAssignment(
                    task.taskId(),
                    task.jobId(),
                    task.perChunkSql(),
                    task.schema(),
                    chunkFile,
                    pollNanos,
                    downloadNanos,
                    downloadedBytes);
        } catch (RuntimeException e) {
            log.warn("Deleting incomplete chunk file for task {} after download failure: {}",
                    shortId(task.taskId()), e.getMessage());
            deleteChunkFile(chunkFile);
            throw e;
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

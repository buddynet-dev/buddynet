package com.amazon.aws.tray_app.worker;

import com.amazon.aws.tray_app.registration.client.NodeIdentityService;
import com.amazon.aws.tray_app.worker.result.QueryResult;
import com.amazon.aws.tray_app.source.task.dto.TaskAssignmentResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Optional;
import java.util.UUID;

/**
 * Handles HTTP calls from the worker role to source nodes.
 */
@Service
public class ClaimTaskService {

    private static final Logger log = LoggerFactory.getLogger(ClaimTaskService.class);

    private final UUID workerId;
    private final RestClient restClient;

    @Autowired
    public ClaimTaskService(NodeIdentityService nodeIdentityService) {
        this.workerId = nodeIdentityService.getNodeId();
        this.restClient = buildRestClient();
    }

    ClaimTaskService(UUID workerId, RestClient restClient) {
        this.workerId = workerId;
        this.restClient = restClient;
    }

    public Optional<TaskAssignmentResponse> claimTask(String sourceUrl) {
        try {
            ResponseEntity<TaskAssignmentResponse> response = restClient.get()
                    .uri(sourceUrl + "/jobs/tasks/poll?workerId={workerId}", workerId)
                    .retrieve()
                    .toEntity(TaskAssignmentResponse.class);

            TaskAssignmentResponse task = response.getBody();
            if (task == null) {
                return Optional.empty();
            }

            return Optional.of(task);
        } catch (RestClientException e) {
            log.warn("Failed to claim task from {}: {}", sourceUrl, e.getMessage());
            return Optional.empty();
        }
    }

    public void reportTaskCompleted(String sourceUrl, TaskAssignmentResponse task, QueryResult result) {
        try {
            restClient.post()
                    .uri(sourceUrl + "/jobs/tasks/{taskId}/complete?workerId={workerId}",
                            task.taskId(), workerId)
                    .body(result)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("Failed to report task {} complete to {}: {}",
                    task.taskId(), sourceUrl, e.getMessage());
        }
    }

    private RestClient buildRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(3000);
        return RestClient.builder().requestFactory(factory).build();
    }

}

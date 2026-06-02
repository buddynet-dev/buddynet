package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.config.RegistryProperties;
import com.amazon.aws.tray_app.registration.dto.ActiveNodeResponse;
import com.amazon.aws.tray_app.registration.dto.HeartbeatResponse;
import com.amazon.aws.tray_app.registration.dto.RegistryStatus;
import com.amazon.aws.tray_app.registration.model.LifecycleState;
import com.amazon.aws.tray_app.registration.model.NodeStatus;
import com.amazon.aws.tray_app.source.job.JobService;
import com.amazon.aws.tray_app.worker.WorkerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.env.Environment;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Coordinates registration and heartbeat calls with the registry service.
 */
@Component
public class RegistryClient implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RegistryClient.class);

    private final RegistryProperties registryProperties;
    private final LocalNodeEndpoint localNodeEndpoint;
    private final RegistrySessionState registrySessionState;
    private final RestClient restClient;
    private final JobService jobService;
    private final WorkerService workerService;

    private Thread heartbeatThread;

    public RegistryClient(RegistryProperties registryProperties,
                          LocalNodeEndpoint localNodeEndpoint,
                          RegistrySessionState registrySessionState,
                          JobService jobService,
                          WorkerService workerService) {
        this.registryProperties = registryProperties;
        this.localNodeEndpoint = localNodeEndpoint;
        this.registrySessionState = registrySessionState;
        this.jobService = jobService;
        this.workerService = workerService;
        this.restClient = buildRestClient();
    }

    public NodeStatus getNodeStatus() {
        return registrySessionState.nodeStatus();
    }

    public RegistryStatus getRegistryStatus() {
        return registrySessionState.registryStatus();
    }

    public List<ActiveNodeResponse> getActiveNodes() {
        try {
            List<ActiveNodeResponse> latestActiveNodes = restClient.get()
                    .uri(registrySessionState.registryBaseUrl() + "/nodes")
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            List<ActiveNodeResponse> nodes = latestActiveNodes != null ? latestActiveNodes : List.of();
            registrySessionState.cacheActiveNodes(nodes);
            return nodes;
        } catch (RestClientException e) {
            log.warn("Failed to fetch active nodes from registry: {}", e.getMessage());
            registrySessionState.markRegistryUnreachable();
            return registrySessionState.activeNodes();
        }
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Environment env = event.getApplicationContext().getEnvironment();
        String localPort = env.getProperty("local.server.port");
        int port = (localPort != null) ? Integer.parseInt(localPort)
                : env.getProperty("server.port", Integer.class, 8080);
        localNodeEndpoint.setPort(port);
        registrySessionState.markNodeReady();

        log.info("Node started - http://{}:{} - id: {}",
                localNodeEndpoint.ip(), localNodeEndpoint.port(), shortId(localNodeEndpoint.nodeId()));

        heartbeatThread = new Thread(this::runLoop, "registry-heartbeat");
        heartbeatThread.setDaemon(true);
        heartbeatThread.start();
    }

    @Override
    public void destroy() throws InterruptedException {
        if (heartbeatThread == null) {
            return;
        }
        heartbeatThread.interrupt();
        heartbeatThread.join();
    }

    private void runLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                switch (registrySessionState.nodeStatus().lifecycleState()) {
                    case IDLE, REGISTERING, HEARTBEAT_FAILED -> attemptRegistration();
                    case REGISTERED -> sendHeartbeat();
                    case STOPPED -> { return; }
                }
            } catch (Exception e) {
                log.error("Unexpected error in heartbeat loop - will retry", e);
            }
            try {
                Thread.sleep(registryProperties.heartbeatIntervalMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        registrySessionState.markStopped();
    }

    private void attemptRegistration() {
        LifecycleState prev = registrySessionState.nodeStatus().lifecycleState();
        registrySessionState.markRegistering();
        if (prev != LifecycleState.REGISTERING) {
            log.info("Registering with registry at {}", registrySessionState.registryBaseUrl());
        }
        try {
            restClient.put()
                    .uri(registrySessionState.registryBaseUrl() + "/nodes/register")
                    .body(localNodeEndpoint.registerRequest())
                    .retrieve()
                    .toBodilessEntity();
            Instant now = Instant.now();
            registrySessionState.markRegistered(now);
            log.info("Registered - {}:{} - id: {}",
                    localNodeEndpoint.ip(), localNodeEndpoint.port(), shortId(localNodeEndpoint.nodeId()));
        } catch (RestClientException e) {
            log.warn("Registration failed: {}", e.getMessage());
            registrySessionState.markRegistryUnreachable();
        }
    }

    private void sendHeartbeat() {
        try {
            boolean hasRunningJob = jobService.hasRunningJob();
            if (registrySessionState.advertisedJobStateChanged(hasRunningJob)) {
                log.info("Heartbeat will advertise hasRunningJob={} for node {}",
                        hasRunningJob, shortId(localNodeEndpoint.nodeId()));
            }

            HeartbeatResponse response = restClient.put()
                    .uri(registrySessionState.registryBaseUrl() + "/nodes/heartbeat")
                    .body(localNodeEndpoint.heartbeatRequest(hasRunningJob))
                    .retrieve()
                    .body(HeartbeatResponse.class);
            if (response != null) {
                List<String> sourceUrls = response.jobNodeUrls() == null ? List.of() : response.jobNodeUrls();
                if (registrySessionState.heartbeatSourceUrlsChanged(sourceUrls)) {
                    log.info("Heartbeat response source URLs updated: {}", sourceUrls);
                }
                workerService.handleHeartbeat(response);
            } else {
                log.warn("Heartbeat returned no response body; clearing remote source URLs");
                registrySessionState.clearHeartbeatSourceUrls();
                workerService.handleHeartbeat(null);
            }
            registrySessionState.markHeartbeatSucceeded(Instant.now());
        } catch (RestClientException e) {
            log.warn("Heartbeat failed: {}", e.getMessage());
            registrySessionState.clearHeartbeatSourceUrls();
            workerService.clearPendingHeartbeatSources();
            registrySessionState.markHeartbeatFailed();
        }
    }

    private RestClient buildRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(3000);
        return RestClient.builder().requestFactory(factory).build();
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}

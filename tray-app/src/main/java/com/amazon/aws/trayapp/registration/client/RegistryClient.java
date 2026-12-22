package com.amazon.aws.trayapp.registration.client;

import com.amazon.aws.trayapp.config.RegistryProperties;
import com.amazon.aws.trayapp.registration.dto.ActiveNodeResponse;
import com.amazon.aws.trayapp.registration.dto.HeartbeatResponse;
import com.amazon.aws.trayapp.registration.dto.RegistryStatus;
import com.amazon.aws.trayapp.registration.model.LifecycleState;
import com.amazon.aws.trayapp.registration.model.NodeStatus;
import com.amazon.aws.trayapp.source.chunking.preparation.PreparedCsvChunkService;
import com.amazon.aws.trayapp.source.job.JobService;
import com.amazon.aws.trayapp.worker.WorkerService;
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
    private final RegistryClientState registryClientState;
    private final RestClient restClient;
    private final JobService jobService;
    private final PreparedCsvChunkService preparedCsvChunkService;
    private final WorkerService workerService;

    private Thread heartbeatThread;

    public RegistryClient(RegistryProperties registryProperties,
                          LocalNodeEndpoint localNodeEndpoint,
                          RegistryClientState registryClientState,
                          JobService jobService,
                          PreparedCsvChunkService preparedCsvChunkService,
                          WorkerService workerService) {
        this.registryProperties = registryProperties;
        this.localNodeEndpoint = localNodeEndpoint;
        this.registryClientState = registryClientState;
        this.jobService = jobService;
        this.preparedCsvChunkService = preparedCsvChunkService;
        this.workerService = workerService;
        this.restClient = buildRestClient();
    }

    public NodeStatus getNodeStatus() {
        return registryClientState.nodeStatus();
    }

    public RegistryStatus getRegistryStatus() {
        return registryClientState.registryStatus();
    }

    public List<ActiveNodeResponse> getActiveNodes() {
        try {
            List<ActiveNodeResponse> latestActiveNodes = restClient.get()
                    .uri(registryClientState.registryBaseUrl() + "/nodes")
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            List<ActiveNodeResponse> nodes = latestActiveNodes != null ? latestActiveNodes : List.of();
            registryClientState.cacheActiveNodes(nodes);
            return nodes;
        } catch (RestClientException e) {
            log.warn("Failed to fetch active nodes from registry: {}", e.getMessage());
            registryClientState.markRegistryUnreachable();
            return registryClientState.activeNodes();
        }
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Environment env = event.getApplicationContext().getEnvironment();
        String localPort = env.getProperty("local.server.port");
        int port = (localPort != null) ? Integer.parseInt(localPort)
                : env.getProperty("server.port", Integer.class, 8080);
        localNodeEndpoint.setPort(port);
        registryClientState.markNodeReady();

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
                switch (registryClientState.nodeStatus().lifecycleState()) {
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
        registryClientState.markStopped();
    }

    private void attemptRegistration() {
        if (registryClientState.registryBaseUrl().isBlank()) {
            return;
        }
        LifecycleState prev = registryClientState.nodeStatus().lifecycleState();
        registryClientState.markRegistering();
        if (prev != LifecycleState.REGISTERING) {
            log.info("Registering with registry at {}", registryClientState.registryBaseUrl());
        }
        try {
            restClient.put()
                    .uri(registryClientState.registryBaseUrl() + "/nodes/register")
                    .body(localNodeEndpoint.registerRequest())
                    .retrieve()
                    .toBodilessEntity();
            Instant now = Instant.now();
            registryClientState.markRegistered(now);
            log.info("Registered - {}:{} - id: {}",
                    localNodeEndpoint.ip(), localNodeEndpoint.port(), shortId(localNodeEndpoint.nodeId()));
        } catch (RestClientException e) {
            log.warn("Registration failed: {}", e.getMessage());
            registryClientState.markRegistryUnreachable();
        }
    }

    private void sendHeartbeat() {
        try {
            boolean hasSharedJob = jobService.hasRunningJob()
                    && !jobService.hasRunningLocalOnlyJob();
            boolean hasWorkerVisibleWork = hasSharedJob
                    || preparedCsvChunkService.hasWorkerVisibleWork();
            if (registryClientState.advertisedJobStateChanged(hasWorkerVisibleWork)) {
                log.info("Heartbeat will advertise workerVisibleWork={} for node {}",
                        hasWorkerVisibleWork, shortId(localNodeEndpoint.nodeId()));
            }

            HeartbeatResponse response = restClient.put()
                    .uri(registryClientState.registryBaseUrl() + "/nodes/heartbeat")
                    .body(localNodeEndpoint.heartbeatRequest(hasWorkerVisibleWork))
                    .retrieve()
                    .body(HeartbeatResponse.class);
            if (response != null) {
                List<String> sourceUrls = response.jobNodeUrls() == null ? List.of() : response.jobNodeUrls();
                if (!sourceUrls.isEmpty()
                        && registryClientState.heartbeatSourceUrlsChanged(sourceUrls)) {
                    log.info("Heartbeat response source URLs updated: {}", sourceUrls);
                }
                workerService.handleHeartbeat(response);
            } else {
                log.warn("Heartbeat returned no response body; retaining known remote source URLs");
                workerService.handleHeartbeat(null);
            }
            registryClientState.markHeartbeatSucceeded(Instant.now());
        } catch (RestClientException e) {
            log.warn("Heartbeat failed: {}", e.getMessage());
            workerService.retainKnownHeartbeatSources();
            registryClientState.markHeartbeatFailed();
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

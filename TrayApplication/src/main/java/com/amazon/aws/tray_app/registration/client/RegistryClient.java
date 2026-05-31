package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.config.RegistryProperties;
import com.amazon.aws.tray_app.registration.dto.ActiveNodeResponse;
import com.amazon.aws.tray_app.registration.dto.HeartbeatRequest;
import com.amazon.aws.tray_app.registration.dto.HeartbeatResponse;
import com.amazon.aws.tray_app.registration.dto.RegisterNodeRequest;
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
import java.util.concurrent.atomic.AtomicReference;

@Component
public class RegistryClient implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RegistryClient.class);

    private final RegistryProperties registryProperties;
    private final RestClient restClient;
    private final UUID nodeId;
    private final String ip;
    private final String baseUrl;
    private final JobService jobService;
    private final WorkerService workerService;

    // Resolved at ApplicationReadyEvent time to handle server.port=0
    private volatile int port;

    private final AtomicReference<NodeStatus> nodeStatus;
    private final AtomicReference<RegistryStatus> registryStatus;

    private Thread heartbeatThread;

    public RegistryClient(RegistryProperties registryProperties,
                          NodeIdentityService nodeIdentityService,
                          LocalIpResolver localIpResolver,
                          JobService jobService,
                          WorkerService workerService) {
        this.registryProperties = registryProperties;
        this.nodeId = nodeIdentityService.getNodeId();
        this.ip = localIpResolver.resolve();
        this.baseUrl = registryProperties.url().stripTrailing().replaceAll("/+$", "");
        this.jobService = jobService;
        this.workerService = workerService;
        this.restClient = buildRestClient();
        this.nodeStatus = new AtomicReference<>(new NodeStatus(nodeId, ip, 0, LifecycleState.IDLE, null));
        this.registryStatus = new AtomicReference<>(new RegistryStatus(false, baseUrl, null));
    }

    public NodeStatus getNodeStatus() {
        return nodeStatus.get();
    }

    public RegistryStatus getRegistryStatus() {
        return registryStatus.get();
    }

    public List<ActiveNodeResponse> getActiveNodes() {
        List<ActiveNodeResponse> activeNodes = restClient.get()
                .uri(baseUrl + "/nodes")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        return activeNodes != null ? activeNodes : List.of();
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Environment env = event.getApplicationContext().getEnvironment();
        String localPort = env.getProperty("local.server.port");
        this.port = (localPort != null) ? Integer.parseInt(localPort)
                : env.getProperty("server.port", Integer.class, 8080);
        nodeStatus.set(new NodeStatus(nodeId, ip, port, LifecycleState.IDLE, null));

        log.info("Node started — http://{}:{} — id: {}", ip, port, shortId(nodeId));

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
                switch (nodeStatus.get().lifecycleState()) {
                    case IDLE, REGISTERING, HEARTBEAT_FAILED -> attemptRegistration();
                    case REGISTERED -> sendHeartbeat();
                    case STOPPED -> { return; }
                }
            } catch (Exception e) {
                log.error("Unexpected error in heartbeat loop — will retry", e);
            }
            try {
                Thread.sleep(registryProperties.heartbeatIntervalMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        nodeStatus.set(snapshot(LifecycleState.STOPPED, nodeStatus.get().registeredAt()));
    }

    private void attemptRegistration() {
        LifecycleState prev = nodeStatus.get().lifecycleState();
        nodeStatus.set(snapshot(LifecycleState.REGISTERING, nodeStatus.get().registeredAt()));
        if (prev != LifecycleState.REGISTERING) {
            log.info("Registering with registry at {}", baseUrl);
        }
        try {
            restClient.put()
                    .uri(baseUrl + "/nodes/register")
                    .body(new RegisterNodeRequest(nodeId, ip, port))
                    .retrieve()
                    .toBodilessEntity();
            Instant now = Instant.now();
            nodeStatus.set(snapshot(LifecycleState.REGISTERED, now));
            registryStatus.set(new RegistryStatus(true, baseUrl, now));
            log.info("Registered — {}:{} — id: {}", ip, port, shortId(nodeId));
        } catch (RestClientException e) {
            log.warn("Registration failed: {}", e.getMessage());
            registryStatus.set(new RegistryStatus(false, baseUrl, Instant.now()));
        }
    }

    private void sendHeartbeat() {
        try {
            boolean hasRunningJob = jobService.hasRunningJob();

            HeartbeatResponse response = restClient.put()
                    .uri(baseUrl + "/nodes/heartbeat")
                    .body(new HeartbeatRequest(nodeId, ip, port, hasRunningJob))
                    .retrieve()
                    .body(HeartbeatResponse.class);
            if (response != null) {
                workerService.handleHeartbeat(response);
                if (response.jobNodeUrls() != null && !response.jobNodeUrls().isEmpty()) {
                    log.debug("Registry reports jobs available at {}", response.jobNodeUrls());
                }
            }
            Instant now = Instant.now();
            nodeStatus.set(snapshot(LifecycleState.REGISTERED, nodeStatus.get().registeredAt()));
            registryStatus.set(new RegistryStatus(true, baseUrl, now));
        } catch (RestClientException e) {
            log.warn("Heartbeat failed: {}", e.getMessage());
            workerService.clearPendingHeartbeatSources();
            nodeStatus.set(snapshot(LifecycleState.HEARTBEAT_FAILED, nodeStatus.get().registeredAt()));
            registryStatus.set(new RegistryStatus(false, baseUrl, Instant.now()));
        }
    }

    private NodeStatus snapshot(LifecycleState state, Instant registeredAt) {
        return new NodeStatus(nodeId, ip, port, state, registeredAt);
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

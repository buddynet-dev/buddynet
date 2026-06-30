package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.config.RegistryProperties;
import com.amazon.aws.tray_app.registration.dto.ActiveNodeResponse;
import com.amazon.aws.tray_app.registration.dto.RegistryStatus;
import com.amazon.aws.tray_app.registration.model.LifecycleState;
import com.amazon.aws.tray_app.registration.model.NodeStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Stores the registry client runtime state that is shared between the
 * heartbeat loop and local status endpoints.
 */
@Component
public class RegistryClientState {

    private final LocalNodeEndpoint localNodeEndpoint;
    private volatile String registryBaseUrl;
    private final AtomicReference<List<ActiveNodeResponse>> activeNodes;
    private final AtomicReference<Boolean> lastAdvertisedHasRunningJob;
    private final AtomicReference<List<String>> lastHeartbeatSourceUrls;
    private final AtomicReference<NodeStatus> nodeStatus;
    private final AtomicReference<RegistryStatus> registryStatus;

    public RegistryClientState(RegistryProperties registryProperties,
                               LocalNodeEndpoint localNodeEndpoint) {
        this.localNodeEndpoint = localNodeEndpoint;
        this.registryBaseUrl = registryProperties.url().stripTrailing().replaceAll("/+$", "");
        this.activeNodes = new AtomicReference<>(List.of());
        this.lastAdvertisedHasRunningJob = new AtomicReference<>();
        this.lastHeartbeatSourceUrls = new AtomicReference<>(List.of());
        this.nodeStatus = new AtomicReference<>(
                localNodeEndpoint.snapshot(LifecycleState.IDLE, null));
        this.registryStatus = new AtomicReference<>(
                new RegistryStatus(false, registryBaseUrl, null, null));
    }

    public String registryBaseUrl() {
        return registryBaseUrl;
    }

    public void updateRegistryUrl(String url) {
        this.registryBaseUrl = url == null ? "" : url.strip().replaceAll("/+$", "");
        nodeStatus.set(localNodeEndpoint.snapshot(LifecycleState.IDLE, null));
        registryStatus.set(new RegistryStatus(false, this.registryBaseUrl, null, null));
        lastAdvertisedHasRunningJob.set(null);
        lastHeartbeatSourceUrls.set(List.of());
    }

    public NodeStatus nodeStatus() {
        return nodeStatus.get();
    }

    public RegistryStatus registryStatus() {
        return registryStatus.get();
    }

    public List<ActiveNodeResponse> activeNodes() {
        return activeNodes.get();
    }

    public void cacheActiveNodes(List<ActiveNodeResponse> nodes) {
        activeNodes.set(nodes);
    }

    public void markRegistryUnreachable() {
        RegistryStatus currentStatus = registryStatus.get();
        registryStatus.set(new RegistryStatus(
                false,
                registryBaseUrl,
                currentStatus.lastSuccessfulHeartbeatAt(),
                Instant.now()));
    }

    public void markNodeReady() {
        nodeStatus.set(localNodeEndpoint.snapshot(LifecycleState.IDLE, null));
    }

    public void markRegistering() {
        nodeStatus.set(localNodeEndpoint.snapshot(
                LifecycleState.REGISTERING,
                nodeStatus.get().registeredAt()));
    }

    public void markRegistered(Instant registeredAt) {
        nodeStatus.set(localNodeEndpoint.snapshot(LifecycleState.REGISTERED, registeredAt));
        RegistryStatus currentStatus = registryStatus.get();
        registryStatus.set(new RegistryStatus(
                true,
                registryBaseUrl,
                registeredAt,
                currentStatus.lastFailedCheckAt()));
    }

    public void markHeartbeatSucceeded(Instant heartbeatAt) {
        nodeStatus.set(localNodeEndpoint.snapshot(
                LifecycleState.REGISTERED,
                nodeStatus.get().registeredAt()));
        RegistryStatus currentStatus = registryStatus.get();
        registryStatus.set(new RegistryStatus(
                true,
                registryBaseUrl,
                heartbeatAt,
                currentStatus.lastFailedCheckAt()));
    }

    public void markHeartbeatFailed() {
        nodeStatus.set(localNodeEndpoint.snapshot(
                LifecycleState.HEARTBEAT_FAILED,
                nodeStatus.get().registeredAt()));
        RegistryStatus currentStatus = registryStatus.get();
        registryStatus.set(new RegistryStatus(
                false,
                registryBaseUrl,
                currentStatus.lastSuccessfulHeartbeatAt(),
                Instant.now()));
    }

    public void markStopped() {
        nodeStatus.set(localNodeEndpoint.snapshot(
                LifecycleState.STOPPED,
                nodeStatus.get().registeredAt()));
    }

    public boolean advertisedJobStateChanged(boolean hasRunningJob) {
        Boolean previousHasRunningJob = lastAdvertisedHasRunningJob.getAndSet(hasRunningJob);
        return previousHasRunningJob == null || previousHasRunningJob != hasRunningJob;
    }

    public boolean heartbeatSourceUrlsChanged(List<String> sourceUrls) {
        List<String> previousSourceUrls = lastHeartbeatSourceUrls.getAndSet(sourceUrls);
        return !previousSourceUrls.equals(sourceUrls);
    }

}

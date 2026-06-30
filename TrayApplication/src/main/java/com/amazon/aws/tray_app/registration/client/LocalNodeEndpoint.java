package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.registration.dto.HeartbeatRequest;
import com.amazon.aws.tray_app.registration.dto.RegisterNodeRequest;
import com.amazon.aws.tray_app.registration.model.LifecycleState;
import com.amazon.aws.tray_app.registration.model.NodeStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Holds the local node identity and advertised network endpoint used when
 * talking to the registry.
 */
@Component
public class LocalNodeEndpoint {

    private final UUID nodeId;
    private volatile String displayName;
    private final String ip;

    // Resolved at ApplicationReadyEvent time to handle server.port=0.
    private volatile int port;

    public LocalNodeEndpoint(NodeIdentityService nodeIdentityService,
                             NodeDisplayNameService nodeDisplayNameService,
                             LocalIpResolver localIpResolver) {
        this.nodeId = nodeIdentityService.getNodeId();
        this.displayName = nodeDisplayNameService.displayName();
        this.ip = localIpResolver.resolve();
    }

    public UUID nodeId() {
        return nodeId;
    }

    public String ip() {
        return ip;
    }

    public String displayName() {
        return displayName;
    }

    public int port() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public void updateDisplayName(String configuredName) {
        this.displayName = NodeDisplayNameService.resolveDisplayName(nodeId, configuredName);
    }

    public String baseUrl() {
        return "http://" + ip + ":" + port;
    }

    public RegisterNodeRequest registerRequest() {
        return new RegisterNodeRequest(nodeId, displayName, ip, port);
    }

    public HeartbeatRequest heartbeatRequest(boolean hasRunningJob) {
        return new HeartbeatRequest(nodeId, displayName, ip, port, hasRunningJob);
    }

    public NodeStatus snapshot(LifecycleState lifecycleState, Instant registeredAt) {
        return new NodeStatus(nodeId, displayName, ip, port, lifecycleState, registeredAt);
    }
}

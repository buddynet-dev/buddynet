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
    private final String ip;

    // Resolved at ApplicationReadyEvent time to handle server.port=0.
    private volatile int port;

    public LocalNodeEndpoint(NodeIdentityService nodeIdentityService,
                             LocalIpResolver localIpResolver) {
        this.nodeId = nodeIdentityService.getNodeId();
        this.ip = localIpResolver.resolve();
    }

    public UUID nodeId() {
        return nodeId;
    }

    public String ip() {
        return ip;
    }

    public int port() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String baseUrl() {
        return "http://" + ip + ":" + port;
    }

    public RegisterNodeRequest registerRequest() {
        return new RegisterNodeRequest(nodeId, ip, port);
    }

    public HeartbeatRequest heartbeatRequest(boolean hasRunningJob) {
        return new HeartbeatRequest(nodeId, ip, port, hasRunningJob);
    }

    public NodeStatus snapshot(LifecycleState lifecycleState, Instant registeredAt) {
        return new NodeStatus(nodeId, ip, port, lifecycleState, registeredAt);
    }
}

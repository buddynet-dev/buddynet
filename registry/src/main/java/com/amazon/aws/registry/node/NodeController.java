package com.amazon.aws.registry.node;

import com.amazon.aws.registry.node.dto.HeartbeatRequest;
import com.amazon.aws.registry.node.dto.HeartbeatResponse;
import com.amazon.aws.registry.node.dto.NodeResponse;
import com.amazon.aws.registry.node.dto.RegisterNodeRequest;
import com.amazon.aws.registry.node.dto.RegisterNodeResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@RequestMapping("/nodes")
public class NodeController {

    private static final Logger log = LoggerFactory.getLogger(NodeController.class);

    private final NodeRegistry nodeRegistry;

    public NodeController(NodeRegistry nodeRegistry) {
        this.nodeRegistry = nodeRegistry;
    }

    @PutMapping("/register")
    public ResponseEntity<RegisterNodeResponse> register(@Valid @RequestBody RegisterNodeRequest dto) {
        NodeRegistry.UpsertResult result = nodeRegistry.upsert(dto.nodeId(), dto.ip(), dto.port());
        if (result.wasKnown()) {
            log.info("Node re-registered: {} ({}:{})", dto.nodeId(), dto.ip(), dto.port());
        } else {
            log.info("Node registered: {} ({}:{})", dto.nodeId(), dto.ip(), dto.port());
        }
        return ResponseEntity.ok(new RegisterNodeResponse(true, result.wasKnown(), dto.nodeId(), result.node().registeredAt()));
    }

    @PutMapping("/heartbeat")
    public ResponseEntity<HeartbeatResponse> heartbeat(@Valid @RequestBody HeartbeatRequest dto) {
        return nodeRegistry.touch(dto.nodeId(), dto.ip(), dto.port(), dto.hasJob())
                .map(node -> {
                    log.debug("Heartbeat: {} ({}:{}) hasJob={}", dto.nodeId(), dto.ip(), dto.port(), dto.hasJob());
                    List<String> jobNodeUrls = nodeRegistry.getJobNodeUrls();
                    return ResponseEntity.ok(new HeartbeatResponse(
                            true,
                            dto.nodeId(),
                            node.lastSeen(),
                            jobNodeUrls
                    ));
                })
                .orElseGet(() -> {
                    log.warn("Heartbeat from unknown node: {} ({}:{})", dto.nodeId(), dto.ip(), dto.port());
                    return ResponseEntity.notFound().<HeartbeatResponse>build();
                });
    }

    @GetMapping
    public ResponseEntity<List<NodeResponse>> getActiveNodes() {
        List<NodeResponse> response = nodeRegistry.getActiveNodes().stream()
                .map(node -> new NodeResponse(node.nodeId(), node.ip(), node.port(), node.lastSeen()))
                .toList();
        return ResponseEntity.ok(response);
    }

}

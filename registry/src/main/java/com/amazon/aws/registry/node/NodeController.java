package com.amazon.aws.registry.node;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import java.util.List;

@RestController
@RequestMapping("/nodes")
public class NodeController {

    private final NodeRegistry nodeRegistry;

    public NodeController(NodeRegistry nodeRegistry) {
        this.nodeRegistry = nodeRegistry;
    }

    @PutMapping("/register")
    public ResponseEntity<NodeRegisterResponse> register(@Valid @RequestBody RegisterNodeDTO dto) {
        boolean alreadyKnown = nodeRegistry.upsert(dto.nodeId(), dto.ip(), dto.port());
        Node node = nodeRegistry.findById(dto.nodeId()).orElseThrow();
        return ResponseEntity.ok(new NodeRegisterResponse(true, alreadyKnown, dto.nodeId(), node.registeredAt()));
    }

    @PutMapping("/heartbeat")
    public ResponseEntity<HeartbeatResponse> heartbeat(@Valid @RequestBody HeartbeatDTO dto) {
        boolean found = nodeRegistry.touch(dto.nodeId(), dto.ip(), dto.port());
        if (!found) {
            return ResponseEntity.notFound().build();
        }
        Node node = nodeRegistry.findById(dto.nodeId()).orElseThrow();
        return ResponseEntity.ok(new HeartbeatResponse(true, dto.nodeId(), node.lastSeen()));
    }

    @GetMapping
    public ResponseEntity<List<NodeResponse>> getActiveNodes() {
    List<NodeResponse> response = nodeRegistry.getActiveNodes().stream()
            .map(node -> new NodeResponse(
                    node.nodeId(),
                    node.ip(),
                    node.port()
            ))
            .toList();

        return ResponseEntity.ok(response);
    }
}
package com.amazon.aws.registry.node;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class NodeRegistry {

    private final ConcurrentHashMap<UUID, Node> table = new ConcurrentHashMap<>();

    public boolean upsert(UUID nodeId, String ip, int port) {
        Instant now = Instant.now();
        boolean[] wasKnown = {false};
        table.compute(nodeId, (id, existing) -> {
            if (existing != null) {
                wasKnown[0] = true;
                return new Node(id, ip, port, existing.registeredAt(), now);
            }
            return new Node(id, ip, port, now, now);
        });
        return wasKnown[0];
    }

    public boolean touch(UUID nodeId, String ip, int port) {
        Instant now = Instant.now();
        boolean[] found = {false};
        table.computeIfPresent(nodeId, (id, existing) -> {
            found[0] = true;
            return new Node(id, ip, port, existing.registeredAt(), now);
        });
        return found[0];
    }

    public Optional<Node> findById(UUID nodeId) {
        return Optional.ofNullable(table.get(nodeId));
    }

    public Node find(String ip, int port) {
        return table.values().stream()
                .filter(n -> n.ip().equals(ip) && n.port() == port)
                .findFirst()
                .orElse(null);
    }

    public int size() {
        return table.size();
    }
}
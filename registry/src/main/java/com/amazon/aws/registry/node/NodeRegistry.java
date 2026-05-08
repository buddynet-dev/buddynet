package com.amazon.aws.registry.node;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.List;

@Component
public class NodeRegistry {

    private final ConcurrentHashMap<UUID, Node> table = new ConcurrentHashMap<>();
    static final long STALENESS_THRESHOLD_MS = 1500L;

    /**
     * Registers a new node or updates an existing one.
     */
    public boolean upsert(UUID nodeId, String ip, int port){
        Instant now = Instant.now();
        AtomicBoolean wasKnown = new AtomicBoolean(false);
        table.compute(nodeId, (id, existing) -> {
            if (existing != null) {
                wasKnown.set(true);
                return new Node(id, ip, port, existing.registeredAt(), now);
            }
            return new Node(id, ip, port, now, now);
        });
        return wasKnown.get();
    }

    /**
     * Updates the heartbeat timestamp of a node.
     */
    public boolean touch(UUID nodeId, String ip, int port) {
        Instant now = Instant.now();
        Node updatedNode = table.computeIfPresent(nodeId, (id, existing) ->
            new Node(id, ip, port, existing.registeredAt(), now)
        );
        return updatedNode != null;
    }

    /**
     * Finds a node by its unique identifier.
     */
    public Optional<Node> findById(UUID nodeId) {
        return Optional.ofNullable(table.get(nodeId));
    }

    public Node find(String ip, int port) {
        return table.values().stream()
                .filter(n -> n.ip().equals(ip) && n.port() == port)
                .findFirst()
                .orElse(null);
    }

    /**
     * Returns all currently active nodes.
     */
    public List<Node> getActiveNodes() {
        Instant cutoff = Instant.now().minusMillis(STALENESS_THRESHOLD_MS);

        return table.values().stream()
                .filter(node -> !node.lastSeen().isBefore(cutoff))
                .toList();
    }

    public int size() {
        return table.size();
    }
}
package com.amazon.aws.registry.node;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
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
    private final long stalenessThresholdMs;
    private final long evictionThresholdMs;

    public NodeRegistry(@Value("${registry.staleness-threshold-ms:1500}") long stalenessThresholdMs) {
        this.stalenessThresholdMs = stalenessThresholdMs;
        this.evictionThresholdMs = stalenessThresholdMs * 10;
    }

    public record UpsertResult(boolean wasKnown, Node node) {}

    /**
     * Registers a new node or updates an existing one. Returns the stored node
     * atomically so callers don't need a second lookup.
     */
    public UpsertResult upsert(UUID nodeId, String ip, int port) {
        Instant now = Instant.now();
        AtomicBoolean wasKnown = new AtomicBoolean(false);
        Node node = table.compute(nodeId, (id, existing) -> {
            if (existing != null) {
                wasKnown.set(true);
                return new Node(id, ip, port, existing.registeredAt(), now);
            }
            return new Node(id, ip, port, now, now);
        });
        return new UpsertResult(wasKnown.get(), node);
    }

    /**
     * Updates the heartbeat timestamp of a node. Returns the updated node, or
     * empty if the node is not in the map.
     */
    public Optional<Node> touch(UUID nodeId, String ip, int port) {
        Instant now = Instant.now();
        return Optional.ofNullable(table.computeIfPresent(nodeId, (id, existing) ->
            new Node(id, ip, port, existing.registeredAt(), now)
        ));
    }

    @Scheduled(fixedRate = 30_000)
    public void evictStaleNodes() {
        Instant cutoff = Instant.now().minusMillis(evictionThresholdMs);
        table.entrySet().removeIf(e -> e.getValue().lastSeen().isBefore(cutoff));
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
        Instant cutoff = Instant.now().minusMillis(stalenessThresholdMs);

        return table.values().stream()
                .filter(node -> !node.lastSeen().isBefore(cutoff))
                .toList();
    }

    public int size() {
        return table.size();
    }
}
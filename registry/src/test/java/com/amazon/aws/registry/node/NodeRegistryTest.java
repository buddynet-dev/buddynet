package com.amazon.aws.registry.node;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NodeRegistryTest {

    private static final UUID NODE_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private final NodeRegistry registry = new NodeRegistry(1500);

    @Test
    void registerStoresTrimmedDisplayName() {
        registry.upsert(NODE_ID, "  Ali's Laptop  ", "192.168.1.5", 8080);

        assertThat(registry.findById(NODE_ID).orElseThrow().displayName()).isEqualTo("Ali's Laptop");
    }

    @Test
    void blankRegisterKeepsExistingDisplayName() {
        registry.upsert(NODE_ID, "Ali's Laptop", "192.168.1.5", 8080);
        registry.upsert(NODE_ID, "   ", "192.168.1.6", 9090);

        Node node = registry.findById(NODE_ID).orElseThrow();
        assertThat(node.displayName()).isEqualTo("Ali's Laptop");
        assertThat(node.ip()).isEqualTo("192.168.1.6");
        assertThat(node.port()).isEqualTo(9090);
    }

    @Test
    void heartbeatCanUpdateDisplayName() {
        registry.upsert(NODE_ID, "Old Name", "192.168.1.5", 8080);

        registry.touch(NODE_ID, "New Name", "192.168.1.5", 8080, false);

        assertThat(registry.findById(NODE_ID).orElseThrow().displayName()).isEqualTo("New Name");
    }
}

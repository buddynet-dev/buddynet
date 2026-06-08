package com.amazon.aws.tray_app.registration.client;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Provides the stable node id used when this process registers with the registry.
 */
@Service
public class NodeIdentityService {

    private final UUID nodeId;

    public NodeIdentityService() {
        this(Path.of(System.getProperty("user.home"), ".config", "tray-app", "node-id"));
    }

    NodeIdentityService(Path nodeIdPath) {
        this.nodeId = resolveNodeId(nodeIdPath);
    }

    public UUID getNodeId() {
        return nodeId;
    }

    private static UUID resolveNodeId(Path path) {
        if (Files.exists(path)) {
            return readExistingNodeId(path);
        }
        return generateAndPersistNodeId(path);
    }

    private static UUID readExistingNodeId(Path path) {
        String content;
        try {
            content = Files.readString(path).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        try {
            return UUID.fromString(content);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "node-id file contains invalid UUID at " + path.toAbsolutePath() + ": " + content);
        }
    }

    private static UUID generateAndPersistNodeId(Path path) {
        UUID generated = UUID.randomUUID();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, generated.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return generated;
    }
}

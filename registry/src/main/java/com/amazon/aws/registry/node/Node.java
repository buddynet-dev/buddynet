package com.amazon.aws.registry.node;

import java.time.Instant;
import java.util.UUID;

public record Node(UUID nodeId, String displayName, String ip, int port, Instant registeredAt, Instant lastSeen) {}

package com.amazon.aws.registry.node.dto;

import java.time.Instant;
import java.util.UUID;

public record NodeResponse(UUID nodeId, String displayName, String ip, int port, Instant lastSeen) {}

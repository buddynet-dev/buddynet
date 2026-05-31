package com.amazon.aws.registry.node.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record HeartbeatResponse(
        boolean acknowledged,
        UUID nodeId,
        Instant lastSeen,
        List<String> jobNodeUrls
) {}

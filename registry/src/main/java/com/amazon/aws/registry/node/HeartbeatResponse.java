package com.amazon.aws.registry.node;

import java.time.Instant;
import java.util.UUID;

public record HeartbeatResponse(boolean acknowledged, UUID nodeId, Instant lastSeen) {}